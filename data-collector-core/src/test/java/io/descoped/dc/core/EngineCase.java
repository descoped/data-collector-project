package io.descoped.dc.core;

import io.descoped.dc.api.Processor;
import io.descoped.dc.api.content.ContentStore;
import io.descoped.dc.api.observer.EngineObserver;
import io.descoped.dc.core.executor.Worker;
import io.descoped.dc.core.executor.WorkerInternals;
import io.descoped.dc.core.executor.WorkerObserver;
import io.descoped.dc.testkit.RunStatus;
import io.descoped.dc.core.health.HealthWorkerResource;
import io.descoped.dc.core.limits.HostLimiters;
import io.descoped.dc.core.observer.EngineObservers;
import io.descoped.dc.test.source.Sites;
import io.descoped.dc.testkit.BuiltWorker;
import io.descoped.dc.testkit.Run;
import io.descoped.dc.testkit.SpecificationCase;
import io.descoped.dc.testkit.engine.CaseEngine;
import io.descoped.dc.testkit.simulator.ScriptedSource;
import io.descoped.dc.testkit.simulator.SimulatedSite;
import io.descoped.dc.testkit.simulator.SourceHost;

import java.net.InetAddress;
import java.net.UnknownHostException;
import java.nio.file.Path;
import java.time.Clock;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.function.UnaryOperator;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * An engine test written as text: the case of the test kit ({@link SpecificationCase}, which says what a case is and
 * what a test asserts), and beside it what only dc's own tests ask of the engine. A test names no class of the engine,
 * so it holds whatever the engine does inside.
 * <p>
 * Every run of a case shares the host limiters of the JVM, as the server's tasks do: two runs of a case on one host
 * press it together. A case starts them from nothing, and asserts when it closes that every place a run took at a
 * host was given back, and that every run found each text and query it evaluated in its worker's tables
 * ({@link CompiledRun}).
 * <p>
 * The worker's guard against addresses it must not reach resolves a host name with the case's resolver, never the
 * system's: a name has the addresses a test gives it ({@link Settings#resolve}), and any other none. So no case
 * resolves a real name.
 * <p>
 * Each case has a scripted source and a host of its own on the loopback address, which close with it, as a case of
 * {@link SpecificationCase#open()} has.
 */
final class EngineCase extends SpecificationCase {

    // the host of the case's scripted source, and of a site it serves
    private final SourceHost host;
    private final Settings settings = new Settings();
    // the engine observers the case listens with, and the health of each worker that has one
    private final List<EngineObserver> listeners = new ArrayList<>();
    private final Map<Worker, AtomicReference<HealthWorkerResource>> healths = new IdentityHashMap<>();
    // the health of the worker being built, or null when it has none
    private AtomicReference<HealthWorkerResource> health;

    private EngineCase(SourceHost host, ScriptedSource source) {
        super(source, host.url(ScriptedSource.NAME));
        this.host = host;
        HostLimiters.shared().clear();
        // what only dc's own tests give a worker, through what the kit gives them of it (CaseEngine), before what a
        // test gives it
        CaseEngine.customize(this, this::customize);
        CaseEngine.onBuilt(this, worker -> {
            if (health != null) {
                healths.put(worker, health);
            }
        });
    }

    /**
     * Starts a case: a scripted source of its own on a host of its own, and a store.
     *
     * @return the case
     */
    public static EngineCase of() {
        SourceHost host = SourceHost.start();
        try {
            ScriptedSource source = new ScriptedSource();
            host.serve(ScriptedSource.NAME, source);
            return new EngineCase(host, source);
        } catch (RuntimeException | Error e) {
            host.close();
            throw e;
        }
    }

    /**
     * Serves a web site a test lays out for a crawl on the case's host, and sends each origin's requests to it, the
     * origin's host the first element of their path (every origin {@code https}), as the site reads them: an origin
     * with no page answers {@code 404}.
     *
     * @param site    the site
     * @param origins the origins, such as {@code https://www.site.test}
     * @return this case
     */
    EngineCase site(SimulatedSite site, String... origins) {
        host.serve(Sites.NAME, site);
        settings.mapping(Sites.mapping(host, origins));
        return this;
    }

    /**
     * The settings a caller gives the worker beside the text; they apply to the runs started after a change.
     *
     * @return the settings
     */
    Settings settings() {
        return settings;
    }

    /**
     * Sets a configuration key for the runs the case starts from now on, such as the number of worker threads
     * ({@code data.collector.worker.threads}) or the request timeout.
     *
     * @param key   the key
     * @param value its value
     * @return this case
     */
    @Override
    public EngineCase configure(String key, String value) {
        super.configure(key, value);
        return this;
    }

    // the runs share the JVM's host limiters, a run with health gets it, and the settings apply
    private void customize(Worker.WorkerBuilder builder, ContentStore store) {
        health = settings.withHealth ? new AtomicReference<>() : null;
        builder.shareHostLimits();
        if (health != null) {
            builder.workerObserver(healthObserver(store, health));
        }
        settings.applyTo(builder);
    }

    /**
     * Gives the builder of every worker the case builds from now on what a test gives it, such as a resolver or a
     * destination check of its own.
     *
     * @param customization what it does with the builder
     * @return this case
     */
    EngineCase worker(Consumer<Worker.WorkerBuilder> customization) {
        return CaseEngine.worker(this, customization);
    }

    /**
     * Builds dc's worker of a text, with what the case gives a worker, and does not run it.
     *
     * @param text the text of the specification
     * @return the worker
     */
    Worker worker(String text) {
        return CaseEngine.worker(build(text));
    }

    /**
     * Starts a run of a specification on its own thread, on the case's store, and gives the run's worker id to the
     * test first, before the run starts: so the test can listen for the run's events by that id, as the server's
     * health does.
     *
     * @param text        the text of the specification
     * @param beforeStart given the worker id before the run starts
     * @return the run
     */
    Run start(String text, Consumer<UUID> beforeStart) {
        BuiltWorker worker = build(text);
        beforeStart.accept(worker.id());
        return start(worker);
    }

    /**
     * Closes the case as the kit does, removes what listens to the engine, then asserts that every run found each text
     * and query it evaluated in its worker's tables, gave back every place it took at a host and left its hosts.
     */
    @Override
    public void close() {
        try {
            super.close();
        } finally {
            host.close();
            CaseEngine.forget(this);
            listeners.forEach(EngineObservers.instance()::remove);
            // the health monitor of a run that never reported its end is still among the engine's observers
            healths.values().stream().map(AtomicReference::get).filter(Objects::nonNull)
                    .forEach(resource -> EngineObservers.instance().remove(resource.getMonitor()));
        }
        // every run found each text and query it evaluated in the tables its worker compiled
        runs().forEach(run -> CompiledRun.assertCompiledNothing(CaseEngine.worker(run)));
        // and gave back every place it took at a host
        assertEquals(0, HostLimiters.shared().openPasses(), "every place at a host is given back");
        // and left every host it joined, so no case's caps hold the next case's runs
        assertEquals(List.of(), HostLimiters.shared().hosts().stream().filter(joined -> joined.runs() > 0).toList(),
                "every run left its hosts");
    }

    /**
     * Listens to the engine with an observer, as a deployment adds one: it is added to the engine's observers now, hears
     * every event of every worker from then on, and is removed when the case closes.
     *
     * @param observer the observer
     */
    void listen(EngineObserver observer) {
        listeners.add(observer);
        EngineObservers.instance().add(observer);
    }

    /**
     * The health of a run started with {@link Settings#health()}: the resource the server lists in {@code /health} as
     * {@code worker-<id>}, made when the run starts.
     *
     * @param run the run
     * @return the resource, or {@code null} when the run has not started or has no health
     */
    HealthWorkerResource health(Run run) {
        AtomicReference<HealthWorkerResource> resource = healths.get(CaseEngine.worker(run));
        return resource == null ? null : resource.get();
    }

    /**
     * A worker observer that gives a run its health as the server's {@code WorkerService} does: when the run starts, a
     * health resource of the worker with the store's monitor, its monitor added to the engine's observers; when the run
     * ends, the monitor removed.
     */
    private static WorkerObserver healthObserver(ContentStore store, AtomicReference<HealthWorkerResource> health) {
        return new WorkerObserver(observable -> {
            health.set(new HealthWorkerResource(observable.workerId(), store.monitor()));
            EngineObservers.instance().add(health.get().getMonitor());
        }, (observable, outcome) -> EngineObservers.instance().remove(health.get().getMonitor()));
    }

    /**
     * An observer of a run that a caller adds beside the case's own: it hears the start and the end. Either may throw,
     * to show what a run does with an observer that fails.
     *
     * @param start  what it does when the run starts
     * @param finish what it does when the run ends, given how it ended
     */
    record Observer(Runnable start, Consumer<RunStatus> finish) {
    }

    /**
     * What a caller gives the worker beside the text of a specification, as the engine tests say it: headers,
     * parameters, a topic, processors, a directory of certificate bundles, observers, more configuration, more origins
     * sent to the case's scripted source, and whether a run closes its topics at its end; and what the
     * embedding API does not have. A case without settings runs a text as the server does, but that its topics stay
     * open, so that a test can read them.
     */
    final class Settings {

        private final Map<String, String> headers = new LinkedHashMap<>();
        private final Map<String, String> parameters = new LinkedHashMap<>();
        private final List<Class<? extends Processor>> processors = new ArrayList<>();
        private final List<Observer> observers = new ArrayList<>();
        private String topic;
        private Path certificates;
        private boolean closeTopics;
        private boolean withHealth;
        private Integer iterations;
        private Integer readAhead;
        private boolean debug;
        private String previous;
        private Clock clock;
        private final Map<String, List<InetAddress>> addresses = new LinkedHashMap<>();
        private UnaryOperator<io.descoped.dc.core.http.Client> httpClient;

        /**
         * Gives a host name the addresses the worker's address guard resolves it to; a name no test gives one has
         * none.
         *
         * @param host      the host name
         * @param addresses the addresses, as literals
         * @return these settings
         */
        Settings resolve(String host, String... addresses) {
            this.addresses.put(host, Stream.of(addresses).map(InetAddress::ofLiteral).toList());
            return this;
        }

        /**
         * Adds a key of configuration, as {@link SpecificationCase#configure} does.
         *
         * @param key   the key
         * @param value the value
         * @return these settings
         */
        Settings configure(String key, String value) {
            EngineCase.this.configure(key, value);
            return this;
        }

        /**
         * Sends the requests for one more origin to the case's scripted source, as {@link SpecificationCase#scripted}
         * does.
         *
         * @param origin the origin, such as {@code https://api.example.no}
         * @return these settings
         */
        Settings route(String origin) {
            EngineCase.this.scripted(origin);
            return this;
        }

        /**
         * Adds pairs of the host mapping as they are given, such as an OAuth issuer's TLS endpoint
         * ({@code OAuthIssuer.startTls()}).
         *
         * @param pairs the pairs, joined with {@code ;}
         * @return these settings
         */
        Settings mapping(String pairs) {
            map(pairs);
            return this;
        }

        /**
         * Binds a credential to its issuers, as {@link SpecificationCase#bindIssuers} does.
         *
         * @param credential the name of the credential
         * @param issuers    the issuers
         * @return these settings
         */
        Settings bind(String credential, String... issuers) {
            bindIssuers(credential, issuers);
            return this;
        }

        /**
         * Binds a secret to its origins, as {@link SpecificationCase#bindOrigins} does.
         *
         * @param secret  the name of the secret
         * @param origins the origins
         * @return these settings
         */
        Settings bindOrigins(String secret, String... origins) {
            EngineCase.this.bindOrigins(secret, origins);
            return this;
        }

        /**
         * Gives the worker secrets, as {@link SpecificationCase#secrets} does.
         *
         * @param directory where the file of secrets is written
         * @param secrets   each secret's name and value
         * @return these settings
         */
        Settings secrets(Path directory, Map<String, String> secrets) {
            EngineCase.this.secrets(directory, secrets);
            return this;
        }

        /**
         * Wraps the worker's HTTP client, for a test that holds the requests and responses dc made.
         *
         * @param wrapper what wraps it
         * @return these settings
         */
        Settings httpClient(UnaryOperator<io.descoped.dc.core.http.Client> wrapper) {
            httpClient = wrapper;
            return this;
        }

        /**
         * Gives the worker a header of its own.
         *
         * @param name  the header's name
         * @param value its value
         * @return these settings
         */
        Settings header(String name, String value) {
            headers.put(name, value);
            return this;
        }

        /**
         * Gives a parameter of the specification a value, as a task does: as text.
         *
         * @param name  the parameter's name
         * @param value its value, given as its text
         * @return these settings
         */
        Settings parameter(String name, Object value) {
            parameters.put(name, String.valueOf(value));
            return this;
        }

        /**
         * Gives the worker a topic of its own.
         *
         * @param topic the topic
         * @return these settings
         */
        Settings topic(String topic) {
            this.topic = topic;
            return this;
        }

        /**
         * Makes a run of a crawl a recrawl of an earlier crawl's topic: the task setting {@code previous}.
         *
         * @param earlier the topic, or {@code null} for none
         * @return these settings
         */
        Settings previous(String earlier) {
            this.previous = earlier;
            return this;
        }

        /**
         * Gives the runs a clock, which a crawl with {@code revisit after} and a feed that carries the time its pass
         * started read the time from.
         *
         * @param time the clock
         * @return these settings
         */
        Settings clock(Clock time) {
            this.clock = time;
            return this;
        }

        /**
         * Registers a processor class, which a {@code process} step names by its qualified name.
         *
         * @param processor the class
         * @return these settings
         */
        Settings processor(Class<? extends Processor> processor) {
            processors.add(processor);
            return this;
        }

        /**
         * Gives the worker a directory of certificate bundles, as the server gives it one.
         *
         * @param directory the directory
         * @return these settings
         */
        Settings certificates(Path directory) {
            certificates = directory;
            return this;
        }

        /**
         * Adds an observer after the case's own.
         *
         * @param observer the observer
         * @return these settings
         */
        Settings observer(Observer observer) {
            observers.add(observer);
            return this;
        }

        /**
         * Makes a run close its topics at its end, as the server's runs do.
         *
         * @return these settings
         */
        Settings closeTopicsAtEnd() {
            closeTopics = true;
            return this;
        }

        /**
         * Gives each run a health resource, as the server gives each of its workers one; {@link EngineCase#health(Run)}
         * reads it.
         *
         * @return these settings
         */
        Settings health() {
            withHealth = true;
            return this;
        }

        /**
         * Gives the worker a limit of its own on the stream: the worker's {@code stopAtNumberOfIterations}.
         *
         * @param limit the limit, or {@code null} for none
         * @return these settings
         */
        Settings stopAtNumberOfIterations(Integer limit) {
            iterations = limit;
            return this;
        }

        /**
         * Gives the worker the most pages a feed reads ahead: the task setting {@code read-ahead}.
         *
         * @param pages the pages
         * @return these settings
         */
        Settings readAhead(int pages) {
            readAhead = pages;
            return this;
        }

        /**
         * Makes the worker log each response, as the task setting {@code debug} does.
         *
         * @return these settings
         */
        Settings debug() {
            debug = true;
            return this;
        }

        private void applyTo(Worker.WorkerBuilder builder) {
            if (httpClient != null) {
                WorkerInternals.httpClient(builder, httpClient);
            }
            Map<String, List<InetAddress>> given = Map.copyOf(addresses);
            WorkerInternals.addressResolver(builder, host -> {
                List<InetAddress> resolved = given.get(host);
                if (resolved == null) {
                    throw new UnknownHostException("a name the case gives no address");
                }
                return resolved;
            });
            headers.forEach(builder::header);
            parameters.forEach(builder::parameter);
            processors.forEach(builder::processor);
            for (Observer observer : observers) {
                builder.workerObserver(new WorkerObserver(observable -> observer.start().run(),
                        (observable, outcome) -> observer.finish().accept(RunStatus.valueOf(outcome.name()))));
            }
            if (topic != null) {
                builder.topic(topic);
            }
            builder.previous(previous);
            if (clock != null) {
                builder.clock(clock);
            }
            if (certificates != null) {
                builder.buildCertificateFactory(certificates);
            }
            if (closeTopics) {
                builder.keepContentStoreOpenOnWorkerCompletion(false);
            }
            if (iterations != null) {
                builder.stopAtNumberOfIterations(iterations);
            }
            if (readAhead != null) {
                builder.readAhead(readAhead);
            }
            if (debug) {
                builder.debug(true);
            }
        }
    }
}
