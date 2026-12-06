package io.descoped.dc.core.engine;

import io.descoped.dc.api.ConfigurationMap;
import io.descoped.dc.api.Processor;
import io.descoped.dc.api.TerminationException;
import io.descoped.dc.api.content.ContentStore;
import io.descoped.dc.api.http.Client;
import io.descoped.dc.api.model.Feed;
import io.descoped.dc.api.model.Rate;
import io.descoped.dc.api.model.Source;
import io.descoped.dc.api.model.Specification;
import io.descoped.dc.api.security.Masking;
import io.descoped.dc.core.fetch.FetcherProviders;
import io.descoped.dc.core.limits.Caps;
import io.descoped.dc.core.limits.HostEvents;
import io.descoped.dc.core.limits.HostLimiters;
import io.descoped.dc.core.limits.RunLimits;
import io.descoped.dc.core.signing.RequestSigning;
import io.descoped.dc.core.signing.SignerProviders;
import io.descoped.dc.core.executor.CommittedPositions;
import io.descoped.dc.core.query.CompiledQueries;
import io.descoped.dc.core.security.CertificateFactory;
import io.descoped.dc.core.value.EvaluationException;
import io.descoped.dc.core.value.Values;

import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Function;

/**
 * The engine, which runs the model of a specification directly. The worker keeps everything around the run (its
 * observers, its topics, what an earlier run committed) and calls {@link #run()}.
 * <p>
 * A run is a group of tasks: the start function runs in it, and every page and item runs on a virtual thread of a
 * group under it. A stop ({@link #stop()}) or a failure cancels everything the run started, and every wait of the run
 * ends then; when {@link #run()} returns, nothing of the run still runs.
 */
public final class ModelEngine {

    /**
     * What a run needs, as plain values.
     *
     * @param model           the model of the specification, checked
     * @param topic           the topic the run writes to
     * @param contentStore    the content store
     * @param client          the HTTP client
     * @param configuration   the configuration
     * @param values          what the values of the specification are read with: the settings of the configuration
     *                        and the functions of the providers
     * @param queries         the specification's queries, compiled
     * @param certificates    the certificate bundles, or {@code null} when none are loaded
     * @param parameters      the values of the specification's parameters, those a task gave and the defaults
     *                        evaluated ({@link #parameters})
     * @param workerHeaders   the headers given to the worker, sent when the specification has none
     * @param limit           the entry limit of the task, or {@code null} for none
     * @param entryCount      the count of the entry limit, kept by the worker over its runs, -1 before it counts
     * @param readAhead       the read-ahead of the task: how many positions a feed counts and has not released
     *                        before it stops asking for the next page; 0 asks for the next page once a page is complete
     * @param debug           whether the run logs each response, as the task's {@code debug} asks
     * @param committed       what an earlier run of the topic committed, read already
     * @param processors      a new processor of a name a {@code process} step gives; it fails for a name the worker
     *                        does not have
     * @param events          what the engine tells about the run
     * @param limiters        the limiters of the hosts the run reaches, shared with the runs that share them
     */
    public record Setup(Specification model, String topic, ContentStore contentStore, Client client,
                        ConfigurationMap configuration, Values values, CompiledQueries queries,
                        CertificateFactory certificates, Map<String, Object> parameters,
                        Map<String, List<String>> workerHeaders, Long limit, AtomicLong entryCount, int readAhead,
                        boolean debug, CommittedPositions committed, Function<String, Processor> processors,
                        EngineEvents events, HostLimiters limiters) {

        /**
         * Checks the setup.
         *
         * @throws NullPointerException if a part that is not optional is {@code null}
         */
        public Setup {
            Objects.requireNonNull(model, "model");
            Objects.requireNonNull(topic, "topic");
            Objects.requireNonNull(contentStore, "contentStore");
            Objects.requireNonNull(client, "client");
            Objects.requireNonNull(configuration, "configuration");
            Objects.requireNonNull(values, "values");
            Objects.requireNonNull(queries, "queries");
            Objects.requireNonNull(parameters, "parameters");
            Objects.requireNonNull(workerHeaders, "workerHeaders");
            Objects.requireNonNull(entryCount, "entryCount");
            Objects.requireNonNull(committed, "committed");
            Objects.requireNonNull(processors, "processors");
            Objects.requireNonNull(events, "events");
            Objects.requireNonNull(limiters, "limiters");
            if (readAhead < 0) {
                throw new IllegalArgumentException("readAhead is less than 0");
            }
        }

        /**
         * The setup without an entry limit, and its count started again.
         *
         * @return the setup
         */
        public Setup withoutLimit() {
            entryCount.set(-1);
            return new Setup(model, topic, contentStore, client, configuration, values, queries, certificates,
                    parameters, workerHeaders, null, entryCount, readAhead, debug, committed, processors, events, limiters);
        }

        /**
         * The setup with other events.
         *
         * @param other what the engine tells about the run
         * @return the setup
         */
        public Setup withEvents(EngineEvents other) {
            return new Setup(model, topic, contentStore, client, configuration, values, queries, certificates,
                    parameters, workerHeaders, limit, entryCount, readAhead, debug, committed, processors, other, limiters);
        }
    }

    private final Setup setup;
    private final RunControl control = new RunControl();

    /**
     * An engine for one run.
     *
     * @param setup what the run needs
     */
    public ModelEngine(Setup setup) {
        this.setup = Objects.requireNonNull(setup, "setup");
    }

    /**
     * Asks the run to stop: what it started is cancelled, and {@link #run()} throws a {@link TerminationException},
     * inside a {@link java.util.concurrent.CompletionException} when a feed ran. A stop before the run starts
     * stops it at once; a stop after its work ended does nothing.
     */
    public void stop() {
        control.stop();
    }

    /**
     * Runs the specification on the calling thread: runs its start function, with the values of the parameters, and
     * returns when everything the run started has ended.
     *
     * @throws TerminationException when the run was stopped (see {@link #stop()})
     * @throws RuntimeException     the run's failure: the first that ended it
     * @throws Error                the run's error
     */
    public void run() {
        if (control.isStopped()) {
            throw new TerminationException();
        }
        try (TaskGroup run = TaskGroup.failFast()) {
            run.fork(() -> {
                try {
                    work();
                } finally {
                    control.ended();
                }
            });
            run.fork(control::awaitStop);
            run.join();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new RuntimeException(e);
        } catch (RuntimeException e) {
            // a stopped run ends with the stop's failure, whichever of its threads was first to end on the stop; a
            // failure of its own that the run had when the stop came is kept beside it
            if (control.isStopped()) {
                RuntimeException stopped = control.stopped();
                if (!isTermination(e)) {
                    stopped.addSuppressed(e);
                }
                throw stopped;
            }
            throw e;
        }
    }

    private static boolean isTermination(Throwable failure) {
        for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
            if (cause instanceof TerminationException) {
                return true;
            }
        }
        return false;
    }

    /**
     * What a run of a specification masks in a manifest, a log and a message: the secret headers of the configuration
     * ({@link Masking#of(ConfigurationMap)}) and the names the specification makes secret by what they hold
     * ({@link Secrets}).
     *
     * @param configuration the configuration
     * @param model         the model of the specification
     * @return the masking
     */
    public static Masking masking(ConfigurationMap configuration, Specification model) {
        return Secrets.of(configuration, model).masking();
    }

    // the run's work: the parameters, which the logins see too, then its start function; the fetchers it opened are
    // closed when it ends, and it leaves the hosts it reached, once nothing of it sends any more
    private void work() {
        Parts parts = parts(null);
        try (RunLimits _ = parts.limits(); RunFetchers _ = parts.fetchers()) {
            parts.logins().runVariables(setup.parameters());
            parts.functions().start(setup.model().start(), Frame.start(setup.parameters()));
        }
    }

    /**
     * Runs one function of the specification on the calling thread, as a dry run of one page: the function runs with
     * the parameters and its arguments, and every call it makes is told and not followed ({@link Rehearsal}). A feed
     * runs its first page: its paging value is the argument of its name when the arguments give one, or else its
     * start's; then its next value is read, and its stop. What the client and the content store of the setup are given
     * is the caller's to record: a dry run gives a client that sends nothing and a store that keeps nothing.
     *
     * @param function  the id of a function of the specification
     * @param arguments the values of the function's parameters, and of a feed's paging value when one is given
     * @return what the steps did; a failure of a step is in it, with what the steps did before it
     */
    public Rehearsal.Outcome rehearse(String function, Map<String, Object> arguments) {
        Rehearsal rehearsal = new Rehearsal();
        Parts parts = parts(rehearsal);
        Page page = null;
        Boolean ends = null;
        String kept = null;
        Map<String, Object> parameters = setup.parameters();
        try {
            Map<String, Object> variables = new LinkedHashMap<>(parameters);
            if (setup.model().functions().get(function) instanceof Feed feed) {
                String name = feed.start().name();
                feed.parameters().forEach(parameter -> variables.put(parameter, arguments.get(parameter)));
                Frame start = Frame.start(variables, parameters);
                Object value = arguments.containsKey(name) ? arguments.get(name)
                        : parts.functions().start(feed, variables, start);
                page = new Page(variables, value, false, rehearsal);
                parts.functions().page(feed, FeedLoop.pageVariables(feed, variables, value), start, page);
                if (FeedLoop.isKept(page)) {
                    String values = FeedLoop.values(feed, variables, parts.secrets().in(feed.id()));
                    kept = FeedLoop.mark(feed, values, page).position();
                    FeedLoop.requireMarkFits(feed, kept, setup.contentStore().limits().maxPositionBytes());
                }
                if (!page.isEndOfStream()) {
                    ends = page.ends();
                }
            } else {
                variables.putAll(arguments);
                page = new Page(variables, null, false, rehearsal);
                parts.functions().alone(function, variables, parameters, page);
            }
            return rehearsal.outcome(page, ends, kept, null);
        } catch (RuntimeException e) {
            return rehearsal.outcome(page, ends, kept, e);
        }
    }

    /**
     * The values of the parameters of a specification, as a run has them: a value given is used as it is, and wins;
     * a default is its value ({@link Values#value}), read in the written order, so that a text reads the parameters
     * before it: a whole number or a boolean is itself, a text its text filled in, a setting its text or nothing, and
     * a call what its function gives.
     *
     * @param model  the model of the specification
     * @param values what the values are read with
     * @param given  the values given for the parameters, with their types
     * @return the values, by name, in the order of the parameters
     * @throws EvaluationException when a default cannot be had; the message names the parameter, never a value
     */
    public static Map<String, Object> parameters(Specification model, Values values, Map<String, Object> given) {
        Map<String, Object> parameters = new LinkedHashMap<>();
        model.parameters().forEach((name, value) -> {
            if (given.containsKey(name)) {
                parameters.put(name, given.get(name));
            } else {
                try {
                    parameters.put(name, values.value(value, parameters, "parameters[" + name + "]"));
                } catch (RuntimeException e) {
                    throw new EvaluationException("The default of the specification's parameter '" + name
                            + "' could not be had", e);
                }
            }
        });
        return parameters;
    }

    /**
     * The topic of a specification, its template filled with the values of its parameters.
     *
     * @param model      the model of the specification
     * @param values     what the values are read with
     * @param parameters the values of its parameters ({@link #parameters})
     * @return the topic
     */
    public static String topic(Specification model, Values values, Map<String, Object> parameters) {
        return values.fill(model.topic(), parameters, "topic");
    }

    // what runs the functions of the run, or of a dry run, the fetchers of a run (none in a dry run) and its limits
    // (none in a dry run)
    private record Parts(Logins logins, Functions functions, Secrets secrets, RunFetchers fetchers, RunLimits limits) {
    }

    private Parts parts(Rehearsal rehearsal) {
        EngineEvents events = setup.events();
        Values values = setup.values();
        Secrets secrets = Secrets.of(setup.configuration(), setup.model());
        Settings settings = Settings.of(setup.configuration(), secrets.masking());
        QueryRunner queries = new QueryRunner(setup.queries());
        Logins logins = new Logins(setup.model().logins(), queries, values, rehearsal != null);
        StreamWriter writer = new StreamWriter(setup.contentStore(), setup.topic(), setup.committed(), events,
                control);
        GrantSigner signer = new GrantSigner(setup.certificates(), values);
        String source = setup.model().source() == null ? null
                : values.fill(setup.model().source().url(), setup.parameters(), "source.url");
        RequestBodies bodies = new RequestBodies(setup.model().identities(), values, signer);
        RequestSender.Shown shown = null;
        if (rehearsal != null) {
            String shownSource = source == null ? null : Values.masked(setup.model().source().url(),
                    setup.parameters(), secrets.masking()::isSecret, "source.url");
            shown = new RequestSender.Shown(rehearsal, shownSource, secrets);
        }
        // the credentials go only to the origins they are for, and a signer signs the requests to the source's
        RequestSender.Credentials credentials = new RequestSender.Credentials(
                new Origins(source, setup.model().logins(), values, setup.parameters()),
                setup.model().source() == null ? null : setup.model().source().signer(),
                new RequestSigning(SignerProviders.installed(), values));
        // the fetchers of providers a run's requests name; a dry run calls none, and answers with the saved response
        RunFetchers fetchers = rehearsal == null
                ? new RunFetchers(FetcherProviders.installed(), setup.configuration(), settings) : null;
        // every attempt of the run passes the limiter of its host; what the source allows is the caps of the host of
        // its URL. A dry run sends nothing, and waits for nothing. Made last, after what can refuse the run, so a run
        // that never starts never joins a host (it would hold its caps there for good)
        RunLimits limits = rehearsal == null ? RunLimits.of(setup.limiters(), caps(setup.model().source(), source),
                settings.places(), settings.limits(), new LimitEvents(events)) : RunLimits.NONE;
        RequestSender sender = new RequestSender(setup.client(), settings, source, setup.model().sourceHeaders(),
                setup.parameters(), setup.workerHeaders(), values, bodies, queries, logins, credentials, events, shown,
                limits, fetchers);
        ItemFanOut items = new ItemFanOut(queries, writer, setup.committed(),
                new EntryLimit(setup.limit(), setup.entryCount()), new Places(settings.places()), events,
                settings.batch());
        Functions functions = new Functions(setup.model().functions(), sender, queries, values, items, writer,
                setup.committed(), new Processes(setup.processors()), secrets, events, control,
                setup.readAhead(), setup.debug(), rehearsal);
        return new Parts(logins, functions, secrets, fetchers, limits);
    }

    // what a source allows (at most n at once, at most n per second or minute) as the caps of the host of its URL
    static Map<String, Caps> caps(Source source, String url) {
        String host = RunLimits.host(url);
        if (source == null || host == null || (source.atOnce() == null && source.rate() == null)) {
            return Map.of();
        }
        Rate rate = source.rate();
        Duration spacing = rate == null ? null
                : Duration.ofNanos(rate.per().getDuration().toNanos() / rate.requests());
        return Map.of(host, new Caps(source.atOnce(), spacing, null, null));
    }

    // the limiter's events, told as the run's
    private record LimitEvents(EngineEvents events) implements HostEvents {

        @Override
        public void limitChanged(String host, int from, int to, String why) {
            events.limitChanged(host, from, to, why);
        }

        @Override
        public void hostPaused(String host, Duration wait, String why) {
            events.hostPaused(host, wait, why);
        }

        @Override
        public void hostBlocked(String host, String why, boolean last) {
            events.hostBlocked(host, why, last);
        }

        @Override
        public void retryRefused(String host) {
            events.retryRefused(host);
        }
    }
}
