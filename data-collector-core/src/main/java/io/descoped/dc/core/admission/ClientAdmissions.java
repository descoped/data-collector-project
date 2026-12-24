package io.descoped.dc.core.admission;

import io.descoped.dc.api.fetch.AdmissionRefusedException;
import io.descoped.dc.api.fetch.AdmissionRefusedException.Reason;
import io.descoped.dc.api.fetch.AdmittedRequest;
import io.descoped.dc.api.ids.TimeOrderedIds;
import io.descoped.dc.api.model.Specification;
import io.descoped.dc.api.plan.Diagnostic;
import io.descoped.dc.core.compile.CompiledModel;
import io.descoped.dc.core.engine.FetcherAdmission;
import io.descoped.dc.core.engine.QueryRunner;
import io.descoped.dc.core.engine.Settings;
import io.descoped.dc.core.limits.HostEvents;
import io.descoped.dc.core.limits.HostLimiters;
import io.descoped.dc.core.limits.HostRules;
import io.descoped.dc.core.limits.RunLimits;
import io.descoped.dc.core.security.Masking;
import io.descoped.dc.core.util.ConfigurationMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.net.URI;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Semaphore;
import java.util.stream.Collectors;

/**
 * The requests that clients outside dc's process send to the hosts the operator declared, admitted by the host limiter
 * the server's tasks share. Each request is a run of its own from its admission to its end: with the rules the operator
 * wrote for the host, it waits for a place, the spacing and the units of the budgets, and its answer is read as an
 * answer to a fetcher's own request is ({@link FetcherAdmission}). So a block is in force for the clients and the tasks
 * alike, and ends for both, and the blocks one request met never end the work of the next.
 * <p>
 * From the first request to a host, a standing run holds the host's rules in force until the server stops. A budget
 * that comes in force starts with a full rate clock, so without it each request between two pauses of a client would
 * have a burst of its own, and a shared store would grant and take back an allotment each time.
 * <p>
 * A host the operator did not declare is not admitted, so a client cannot fill the limiter with names. A request whose
 * client never tells its end gives its place back after {@link #LIFETIME}, and at most {@value #MOST} are open or
 * waiting at once.
 */
public final class ClientAdmissions implements AutoCloseable {

    /**
     * How long an admitted request holds its place at most.
     */
    public static final Duration LIFETIME = Duration.ofMinutes(15);

    /**
     * The most requests admitted or waiting at once.
     */
    static final int MOST = 256;

    private static final String STOPPING = "The server is stopping";

    private static final Logger LOG = LoggerFactory.getLogger(ClientAdmissions.class);

    // what the operator said of one host, and the queries its cost lines read an answer with
    private record Declared(HostRules rules, QueryRunner queries) {
    }

    private final Map<String, Declared> hosts;
    private final HostLimiters registry;
    private final Settings settings;
    private final Duration lifetime;
    private final Map<UUID, Admission> open = new ConcurrentHashMap<>();
    private final Semaphore room = new Semaphore(MOST);
    // the run that holds the rules of the hosts in force
    private final RunLimits standing;
    private volatile boolean closed;

    ClientAdmissions(Map<URI, Specification> hosts, Map<String, String> configuration, HostLimiters registry,
                     Duration lifetime) {
        ConfigurationMap read = new ConfigurationMap(new LinkedHashMap<>(configuration));
        this.settings = Settings.of(read, Masking.of(read));
        this.registry = registry;
        this.lifetime = lifetime;
        Map<String, Declared> declared = new LinkedHashMap<>();
        hosts.forEach((origin, text) -> {
            CompiledModel compiled = CompiledModel.compile(text);
            if (compiled.hasErrors()) {
                throw new IllegalArgumentException("The limits of " + origin + " do not compile: "
                        + compiled.diagnostics().stream().filter(Diagnostic::isError).map(Diagnostic::code).distinct()
                        .collect(Collectors.joining(", ")));
            }
            String name = Objects.requireNonNull(RunLimits.host(origin.toString()), "host");
            HostRules rules = text.source().limits() == null ? HostRules.NONE : HostRules.of(text.source().limits());
            if (declared.putIfAbsent(name, new Declared(rules, new QueryRunner(compiled.queries()))) != null) {
                throw new IllegalArgumentException("Two declarations are for the host " + name);
            }
        });
        this.hosts = Map.copyOf(declared);
        Map<String, HostRules> rules = new LinkedHashMap<>();
        declared.forEach((host, of) -> rules.put(host, of.rules()));
        this.standing = limits(rules);
    }

    private RunLimits limits(Map<String, HostRules> rules) {
        return RunLimits.of(registry, rules, settings.places(), settings.limits(), HostEvents.NONE);
    }

    /**
     * The admissions of the server, at the limiter its tasks share.
     *
     * @param hosts         the hosts, each by its origin, with a checked specification whose source has the host's
     *                      {@code limits} block; nothing else of it is read
     * @param configuration the server's configuration, whose {@code data.collector.limits.*} hold as they do for a run
     * @return the admissions
     * @throws IllegalArgumentException when two are for one host, or a setting is not of its form
     */
    public static ClientAdmissions of(Map<URI, Specification> hosts, Map<String, String> configuration) {
        return new ClientAdmissions(hosts, configuration, HostLimiters.shared(), LIFETIME);
    }

    /**
     * Whether the operator declared the host of a URL.
     *
     * @param url the URL
     * @return {@code true} when a request to it can be admitted
     */
    public boolean declares(URI url) {
        String host = RunLimits.host(url.toString());
        return host != null && hosts.containsKey(host);
    }

    /**
     * Waits until a request may be sent, and holds its place until the admission is answered, given up or expired.
     *
     * @param url    the URL of the request, of a declared host
     * @param method its method
     * @param within the longest it waits
     * @return the admission
     * @throws AdmissionRefusedException when the host blocked dc, a budget of it is spent, or the request would not
     *                                   start within the time; it must not be sent
     * @throws InterruptedException      when the thread is interrupted while it waits; it took nothing then
     * @throws IllegalArgumentException  when the host is not declared
     */
    public Admission admit(URI url, String method, Duration within)
            throws AdmissionRefusedException, InterruptedException {
        String host = RunLimits.host(url.toString());
        Declared declared = host == null ? null : hosts.get(host);
        if (declared == null) {
            throw new IllegalArgumentException("The host is not declared");
        }
        if (closed) {
            throw new AdmissionRefusedException(Reason.LATE, STOPPING);
        }
        if (!room.tryAcquire()) {
            throw new AdmissionRefusedException(Reason.LATE, "At most " + MOST + " requests of clients are admitted or"
                    + " waiting at once");
        }
        RunLimits limits = limits(Map.of(host, declared.rules()));
        AdmittedRequest request;
        try {
            standing.join(url.toString());
            request = FetcherAdmission.admit(limits, declared.queries(), url, method, null, within);
        } catch (AdmissionRefusedException | InterruptedException | RuntimeException e) {
            limits.close();
            room.release();
            throw e;
        }
        Admission admission = new Admission(TimeOrderedIds.generate(), host, limits, request);
        open.put(admission.id, admission);
        admission.expires();
        if (closed) {
            admission.close();
            throw new AdmissionRefusedException(Reason.LATE, STOPPING);
        }
        return admission;
    }

    /**
     * An admitted request that has not ended.
     *
     * @param id its id
     * @return the admission, or {@code null} when there is none: it ended or expired
     */
    public Admission find(UUID id) {
        return open.get(id);
    }

    /**
     * Gives back every place still held, and admits nothing more.
     */
    @Override
    public void close() {
        closed = true;
        List.copyOf(open.values()).forEach(Admission::close);
        standing.close();
    }

    /**
     * One admitted request of a client. It ends once: answered, failed, given up or expired.
     */
    public final class Admission implements AutoCloseable {

        private final UUID id;
        private final String host;
        private final RunLimits limits;
        private final AdmittedRequest request;
        private volatile Thread expiry;

        private Admission(UUID id, String host, RunLimits limits, AdmittedRequest request) {
            this.id = id;
            this.host = host;
            this.limits = limits;
            this.request = request;
        }

        private void expires() {
            expiry = Thread.ofVirtual().name("dc-admission-expiry").start(() -> {
                try {
                    Thread.sleep(lifetime);
                } catch (InterruptedException _) {
                    return;
                }
                if (ends()) {
                    LOG.warn("A client's request to {} was not reported within {}: its permit is released", host,
                            lifetime);
                    giveBack(request::close);
                }
            });
        }

        // the one who takes it out of the open ones ends it
        private boolean ends() {
            return open.remove(id, this);
        }

        private void giveBack(Runnable end) {
            try (limits) {
                end.run();
            } finally {
                room.release();
            }
        }

        private boolean end(Runnable end) {
            if (!ends()) {
                return false;
            }
            Thread waits = expiry;
            if (waits != null) {
                waits.interrupt();
            }
            giveBack(end);
            return true;
        }

        /**
         * The id of the admission.
         *
         * @return the id, a UUIDv7
         */
        public UUID id() {
            return id;
        }

        /**
         * Whether a cost line of the host reads the document the client gives with its answer.
         *
         * @return {@code true} when it does
         */
        public boolean readsBody() {
            return request.readsBody();
        }

        /**
         * Tells the answer to the request, and gives its place back.
         *
         * @param status  the status
         * @param headers the headers the limiter may read
         * @param body    the document a cost line reads, or {@code null} for none
         * @return what the limiter made of it, or {@code null} when the request had ended before
         */
        public Verdict answered(int status, Map<String, List<String>> headers, byte[] body) {
            Verdict[] verdict = new Verdict[1];
            boolean mine = end(() -> verdict[0] = request.answered(status, headers, body) ? Verdict.ACCEPTED
                    : Verdict.BLOCKED);
            return mine ? verdict[0] : null;
        }

        /**
         * Tells that the request got no answer, and gives its place back.
         *
         * @return {@code false} when the request had ended before
         */
        public boolean failed() {
            return end(request::failed);
        }

        /**
         * Gives the place back with nothing told: the request was not sent, or was given up.
         *
         * @return {@code false} when the request had ended before
         */
        public boolean giveUp() {
            return end(request::close);
        }

        @Override
        public void close() {
            giveUp();
        }
    }

    /**
     * What the limiter made of an answer.
     */
    public enum Verdict {
        /**
         * The answer of a host that has not blocked the client.
         */
        ACCEPTED,
        /**
         * A block: no request to the host is admitted until its cool-down ends.
         */
        BLOCKED
    }
}
