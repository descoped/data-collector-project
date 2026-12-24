package io.descoped.dc.core.executor;

import io.descoped.dc.api.Processor;
import io.descoped.dc.api.content.ContentStore;
import io.descoped.dc.api.error.RunFailedException;
import io.descoped.dc.api.model.Specification;
import io.descoped.dc.api.connector.ConnectorProvider;
import io.descoped.dc.api.model.api.Feed;
import io.descoped.dc.api.model.api.Limits;
import io.descoped.dc.api.model.api.LimitsFor;
import io.descoped.dc.api.model.api.Rate;
import io.descoped.dc.api.model.api.Signer;
import io.descoped.dc.api.model.api.Source;
import io.descoped.dc.api.model.connector.Connector;
import io.descoped.dc.api.model.crawl.Crawl;
import io.descoped.dc.api.model.journey.ByRequests;
import io.descoped.dc.api.model.journey.Journey;
import io.descoped.dc.api.observer.LimitWindow;
import io.descoped.dc.api.plan.Origin;
import io.descoped.dc.core.api.FeedLoop;
import io.descoped.dc.core.api.Frame;
import io.descoped.dc.core.api.Functions;
import io.descoped.dc.core.api.ItemFanOut;
import io.descoped.dc.core.api.Processes;
import io.descoped.dc.core.auth.GrantSigner;
import io.descoped.dc.core.auth.Logins;
import io.descoped.dc.core.connector.ConnectorProviders;
import io.descoped.dc.core.connector.WalkLoop;
import io.descoped.dc.core.crawl.CrawlLoop;
import io.descoped.dc.core.crawl.CrawlPlan;
import io.descoped.dc.core.crawl.CrawlSettings;
import io.descoped.dc.core.credential.CredentialStore;
import io.descoped.dc.core.credential.SigningKeys;
import io.descoped.dc.core.engine.AcceptDefaults;
import io.descoped.dc.core.engine.EngineEvents;
import io.descoped.dc.core.engine.EntryLimit;
import io.descoped.dc.core.engine.Listing;
import io.descoped.dc.core.engine.Origins;
import io.descoped.dc.core.engine.Fetched;
import io.descoped.dc.core.engine.Page;
import io.descoped.dc.core.engine.Places;
import io.descoped.dc.core.engine.QueryRunner;
import io.descoped.dc.core.engine.Rehearsal;
import io.descoped.dc.core.engine.RequestBodies;
import io.descoped.dc.core.engine.RequestSender;
import io.descoped.dc.core.engine.RunControl;
import io.descoped.dc.core.engine.RunFetchers;
import io.descoped.dc.core.engine.Secrets;
import io.descoped.dc.core.engine.Settings;
import io.descoped.dc.core.engine.StartRun;
import io.descoped.dc.core.engine.StreamWriter;
import io.descoped.dc.core.engine.TaskGroup;
import io.descoped.dc.core.engine.TopicState;
import io.descoped.dc.core.fetch.FetcherProviders;
import io.descoped.dc.core.http.AddressGuard;
import io.descoped.dc.core.http.Client;
import io.descoped.dc.core.http.HostMappingClient;
import io.descoped.dc.core.journey.ApiJourneyRun;
import io.descoped.dc.core.journey.JourneyRun;
import io.descoped.dc.core.limits.Caps;
import io.descoped.dc.core.limits.HostEvents;
import io.descoped.dc.core.limits.HostLimiters;
import io.descoped.dc.core.limits.HostPreview;
import io.descoped.dc.core.limits.HostRules;
import io.descoped.dc.core.limits.RunLimits;
import io.descoped.dc.core.limits.Signals;
import io.descoped.dc.core.query.CompiledQueries;
import io.descoped.dc.core.security.CertificateContext;
import io.descoped.dc.core.security.CertificateFactory;
import io.descoped.dc.core.security.Masking;
import io.descoped.dc.core.signing.RequestSigning;
import io.descoped.dc.core.signing.SignerProviders;
import io.descoped.dc.core.util.ConfigurationMap;
import io.descoped.dc.core.value.EvaluationException;
import io.descoped.dc.core.value.Values;

import java.net.URI;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;
import java.util.stream.Stream;

/**
 * The engine, which runs the model of a specification directly. The worker keeps everything around the run (its
 * observers, its topics, what an earlier run committed) and calls {@link #run()}.
 * <p>
 * A run is a group of tasks: the start function runs in it, and every page and item runs on a virtual thread of a
 * group under it. A stop ({@link #stop()}) or a failure cancels everything the run started, and every wait of the run
 * ends then; when {@link #run()} returns, nothing of the run still runs.
 */
final class ModelEngine {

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
     * @param credentials     the worker's credentials: its secrets and the issuers each credential is bound to
     * @param parameters      the values of the specification's parameters, those a task gave and the defaults
     *                        evaluated ({@link #parameters})
     * @param given           the names of the parameters a task gave a value, which wins over a value a feed carries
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
     * @param guard           the guard against addresses dc must not reach, which every request and redirect passes
     * @param previous        of a recrawl, the topic of the earlier crawl it compares with, or {@code null}
     * @param clock           what the time is read from: the start of a feed's pass, which {@code carry ... = started}
     *                        keeps, and a crawl's {@code revisit after}
     */
    record Setup(Specification model, String topic, ContentStore contentStore, Client client,
                        ConfigurationMap configuration, Values values, CompiledQueries queries,
                        CertificateFactory certificates, CredentialStore credentials,
                        Map<String, Object> parameters, Set<String> given,
                        Map<String, List<String>> workerHeaders, Long limit, AtomicLong entryCount, int readAhead,
                        boolean debug, TopicState committed, Function<String, Processor> processors,
                        EngineEvents events, HostLimiters limiters, AddressGuard guard, String previous,
                        Clock clock) {

        /**
         * Checks the setup.
         *
         * @throws NullPointerException if a part that is not optional is {@code null}
         */
        Setup {
            Objects.requireNonNull(model, "model");
            Objects.requireNonNull(topic, "topic");
            Objects.requireNonNull(contentStore, "contentStore");
            Objects.requireNonNull(client, "client");
            Objects.requireNonNull(configuration, "configuration");
            Objects.requireNonNull(values, "values");
            Objects.requireNonNull(credentials, "credentials");
            Objects.requireNonNull(queries, "queries");
            Objects.requireNonNull(parameters, "parameters");
            given = Set.copyOf(given);
            Objects.requireNonNull(workerHeaders, "workerHeaders");
            Objects.requireNonNull(entryCount, "entryCount");
            Objects.requireNonNull(committed, "committed");
            Objects.requireNonNull(processors, "processors");
            Objects.requireNonNull(events, "events");
            Objects.requireNonNull(limiters, "limiters");
            Objects.requireNonNull(guard, "guard");
            Objects.requireNonNull(clock, "clock");
            if (readAhead < 0) {
                throw new IllegalArgumentException("readAhead is less than 0");
            }
        }

        /**
         * The setup with other events.
         *
         * @param other what the engine tells about the run
         * @return the setup
         */
        Setup withEvents(EngineEvents other) {
            return new Setup(model, topic, contentStore, client, configuration, values, queries, certificates,
                    credentials, parameters, given, workerHeaders, limit, entryCount, readAhead, debug, committed,
                    processors, other,
                    limiters, guard, previous, clock);
        }
    }

    private final Setup setup;
    private final RunControl control = new RunControl();

    /**
     * An engine for one run.
     *
     * @param setup what the run needs
     */
    ModelEngine(Setup setup) {
        this.setup = Objects.requireNonNull(setup, "setup");
    }

    /**
     * Asks the run to stop: what it started is cancelled, and {@link #run()} throws a {@link TerminationException},
     * inside a {@link java.util.concurrent.CompletionException} when a feed ran. A stop before the run starts
     * stops it at once; a stop after its work ended does nothing.
     */
    void stop() {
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
    void run() {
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
    static Masking masking(ConfigurationMap configuration, Specification model) {
        return Secrets.of(configuration, model).masking();
    }

    // the run's work: every secret, every key a signer signs with and every login's credential checked against what
    // the operator bound it to, the parameters, which the logins see too, then its start function; the fetchers it
    // opened are closed when it ends, and it leaves the hosts it reached, once nothing of it sends any more
    private void work() {
        Parts parts = parts(null);
        try (var _ = parts.limits(); var _ = parts.fetchers()) {
            setup.credentials().requireSecretsBound(setup.model());
            requireKeysBound(parts.signing());
            parts.logins().runVariables(setup.parameters());
            parts.logins().requireBoundCredentials();
            parts.logins().holdRefreshTokens();
            parts.functions().start(setup.model().start(), Frame.start(setup.parameters()));
        } finally {
            parts.logins().close();
        }
    }

    // a client of a login's own that offers a certificate bundle in TLS (client tls), as the run's client is made:
    // its connect timeout and host mapping; null when the bundle is not loaded
    private static Client tlsClient(CertificateFactory certificates, ConfigurationMap configuration, String bundle) {
        if (certificates == null || !certificates.getBundleNames().contains(bundle)) {
            return null;
        }
        CertificateContext context = certificates.getCertificateContext(bundle);
        Client.Builder builder = Client.newClientBuilder().sslContext(context.sslContext())
                .x509TrustManager(context.trustManager());
        builder.connectTimeout(Settings.connectTimeout(configuration));
        Client client = builder.build();
        String mapping = configuration.asMap().get("data.collector.http.host-mapping");
        return mapping == null ? client : HostMappingClient.of(client, mapping);
    }

    /**
     * Runs one function of the specification on the calling thread, as a dry run of one page: the function runs with
     * the parameters and its arguments, and every call it makes is told and not followed ({@link Rehearsal}). A feed
     * runs its first page: its paging value is the argument of its name when the arguments give one, or else its
     * start's; then its next value is read, and its stop. A crawl fetches one entry: its URL, or the argument
     * {@value CrawlLoop#URL_ARGUMENT}, at the depth of the argument {@value CrawlLoop#DEPTH_ARGUMENT} (0 when none is
     * given), without reading robots.txt ({@link CrawlLoop#rehearse}). What the client and the content store of the setup
     * are given is the caller's to record: a dry run gives a client that sends nothing and a store that keeps nothing.
     *
     * @param function  the id of a function of the specification
     * @param arguments the values of the function's parameters, and of a feed's paging value when one is given
     * @return what the steps did; a failure of a step is in it, with what the steps did before it
     */
    Rehearsal.Outcome rehearse(String function, Map<String, Object> arguments) {
        Rehearsal rehearsal = new Rehearsal();
        if (setup.model().functions().get(function) instanceof Crawl) {
            // a crawl's one entry: its URL, or the argument url, at the depth of the argument depth, or 0
            try {
                CrawlLoop loop = parts(rehearsal).crawl();
                Object url = arguments.get(CrawlLoop.URL_ARGUMENT);
                Object depth = arguments.get(CrawlLoop.DEPTH_ARGUMENT);
                loop.rehearse(url == null ? null : url.toString(), depth == null ? 0
                        : ((Number) depth).intValue(), rehearsal);
                return rehearsal.outcome(null, null, null, null);
            } catch (RuntimeException e) {
                return rehearsal.outcome(null, null, null, e);
            }
        }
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
                        : parts.functions().start(feed, variables, start, false);
                page = new Page(variables, value, null, rehearsal);
                parts.functions().page(feed, FeedLoop.pageVariables(feed, variables, value), start, page);
                if (FeedLoop.isKept(page)) {
                    String values = Listing.values(feed.parameters(), feed.headers(), variables,
                            parts.secrets().in(feed.id()));
                    kept = FeedLoop.fields(feed, FeedLoop.key(feed), values, page).toString();
                }
                if (!page.isEndOfStream()) {
                    ends = page.ends();
                }
            } else {
                variables.putAll(arguments);
                page = new Page(variables, null, null, rehearsal);
                parts.functions().alone(function, variables, parameters, page);
            }
            return rehearsal.outcome(page, ends, kept, null);
        } catch (RuntimeException e) {
            return rehearsal.outcome(page, ends, kept, e);
        }
    }

    /**
     * Sends the one request of a request function, or of the first page of a feed, as a run sends it: every secret,
     * key and credential checked against what the operator bound it to, the function's login run, each attempt at its
     * host's gate and through the address guard, each redirect followed. No step runs on the answer, nothing is
     * stored, and a {@code retry while} is not followed. A feed's paging value is the argument of its name when the
     * arguments give one, or else its start's, which sends the start's request when it has one. It returns when
     * nothing of the probe runs any more.
     *
     * @param function  the id of a request function or a feed of the specification
     * @param arguments the values of the function's parameters, and of a feed's paging value when one is given
     * @param within    how long the probe may take; past it, it is stopped as a run is
     * @return the answer, which the caller reads and then {@linkplain Fetched#deleteFile() deletes the file of}
     * @throws RunFailedException when the time passed before the answer ({@code probe.timeout})
     * @throws RuntimeException   the failure of the request, of its login or of a check before it
     */
    Fetched probe(String function, Map<String, Object> arguments, Duration within) {
        AtomicReference<Fetched> answer = new AtomicReference<>();
        // the deadline stops the probe as a stop stops a run: the wait for a stop ends, and its failure ends the group,
        // which interrupts the request wherever it waits
        Thread deadline = Thread.ofVirtual().name("dc-probe-deadline").start(() -> {
            try {
                Thread.sleep(within);
                control.stop();
            } catch (InterruptedException _) {
                Thread.currentThread().interrupt();
            }
        });
        try (TaskGroup run = TaskGroup.failFast()) {
            run.fork(() -> {
                try {
                    answer.set(probed(function, arguments));
                } finally {
                    control.ended();
                }
            });
            run.fork(control::awaitStop);
            run.join();
            return answer.get();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            discard(answer.get());
            throw new RuntimeException(e);
        } catch (RuntimeException e) {
            discard(answer.get());
            if (control.isStopped()) {
                throw new RunFailedException("probe.timeout: The source did not respond within "
                        + within.toSeconds() + " seconds");
            }
            throw e;
        } finally {
            deadline.interrupt();
        }
    }

    private static void discard(Fetched fetched) {
        if (fetched != null) {
            fetched.deleteFile();
        }
    }

    // the probe's work, as a run's: what the run checks before it sends, then the one request; the fetchers it opened
    // are closed when it ends, and it leaves the hosts it reached
    private Fetched probed(String function, Map<String, Object> arguments) {
        Parts parts = parts(null);
        try (var _ = parts.limits(); var _ = parts.fetchers()) {
            setup.credentials().requireSecretsBound(setup.model());
            requireKeysBound(parts.signing());
            Map<String, Object> parameters = setup.parameters();
            parts.logins().runVariables(parameters);
            parts.logins().requireBoundCredentials();
            parts.logins().holdRefreshTokens();
            Map<String, Object> variables = new LinkedHashMap<>(parameters);
            if (setup.model().functions().get(function) instanceof Feed feed) {
                String name = feed.start().name();
                feed.parameters().forEach(parameter -> variables.put(parameter, arguments.get(parameter)));
                Object value = arguments.containsKey(name) ? arguments.get(name)
                        : parts.functions().start(feed, variables, Frame.start(variables, parameters), false);
                return parts.functions().fetch(function, FeedLoop.pageVariables(feed, variables, value));
            }
            variables.putAll(arguments);
            return parts.functions().fetch(function, variables);
        } finally {
            parts.logins().close();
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
    static Map<String, Object> parameters(Specification model, Values values, Map<String, Object> given) {
        Map<String, Object> parameters = new LinkedHashMap<>();
        model.parameters().forEach((name, value) -> {
            if (given.containsKey(name)) {
                parameters.put(name, given.get(name));
            } else {
                try {
                    parameters.put(name, values.value(value, parameters, "parameters[" + name + "]"));
                } catch (RuntimeException e) {
                    throw new EvaluationException("The default of the specification's parameter '" + name
                            + "' could not be evaluated", e);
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
    static String topic(Specification model, Values values, Map<String, Object> parameters) {
        return values.fillPublic(model.topic(), parameters, "topic");
    }

    // what runs the functions of the run, or of a dry run, the fetchers of a run (none in a dry run) and its limits
    // (none in a dry run)
    private record Parts(Logins logins, Functions functions, Secrets secrets, RunFetchers fetchers, RunLimits limits,
                         RequestSigning signing, CrawlLoop crawl) {
    }

    // every key a signer of the specification signs with is bound to the origins of the requests it may sign, checked
    // before the run sends anything
    private void requireKeysBound(RequestSigning signing) {
        for (Signer signer : Secrets.signersOf(setup.model())) {
            signing.keys(signer).forEach((argument, key) -> setup.credentials().requireKeyBound("the argument "
                    + argument + " of the signer " + signer.provider() + "." + signer.name(), key));
        }
    }

    private Parts parts(Rehearsal rehearsal) {
        EngineEvents events = setup.events();
        Values values = setup.values();
        Secrets secrets = Secrets.of(setup.configuration(), setup.model());
        Settings settings = Settings.of(setup.configuration(), secrets.masking());
        QueryRunner queries = new QueryRunner(setup.queries());
        String source = setup.model().source() == null ? null
                : values.fillPublic(setup.model().source().url(), setup.parameters(), "source.url");
        // what the text says of each host, filled in once from the source's URL as filled above; a run fails here when
        // it cannot be had, and a dry run is told why
        Map<String, HostRules> hostRules;
        String refused = null;
        try {
            hostRules = rules(setup.model().source(), source, values, setup.parameters());
        } catch (RunFailedException e) {
            if (rehearsal == null) {
                throw e;
            }
            hostRules = Map.of();
            refused = e.getMessage();
        }
        // a crawl, filled in and checked before anything is sent; the hosts of its scope are hosts the text writes,
        // and one the text says nothing of has the crawl's defaults
        CrawlPlan plan = null;
        Set<String> written = new HashSet<>(Origins.written(setup.model()));
        Crawl crawl = setup.model().functions().values().stream().filter(Crawl.class::isInstance)
                .map(Crawl.class::cast).findFirst().orElse(null);
        if (crawl != null) {
            CrawlSettings crawling = CrawlSettings.of(setup.configuration());
            plan = CrawlPlan.of(crawl, source, values, setup.parameters(), crawling, setup.previous());
            written.addAll(plan.hosts());
            hostRules = crawlDefaults(hostRules, plan.hosts(), crawling);
        }
        Origins origins = new Origins(source, setup.model().logins(), values, setup.parameters(), hostRules.keySet(),
                written, Origins.ofItsOwnOnly(setup.model()));
        Logins logins = new Logins(setup.model().logins(), queries, values,
                new GrantSigner(setup.certificates(), setup.credentials(), values), setup.credentials(),
                bundle -> tlsClient(setup.certificates(), setup.configuration(), bundle),
                setup.limiters().renewals(), origins::forLogin, rehearsal != null);
        StreamWriter writer = new StreamWriter(setup.contentStore(), setup.topic(), setup.committed(), events,
                control);
        RequestBodies bodies = new RequestBodies(values);
        RequestSender.Shown shown = null;
        if (rehearsal != null) {
            String shownSource = source == null ? null : Values.masked(setup.model().source().url(),
                    setup.parameters(), secrets.masking()::isSecret, "source.url");
            shown = new RequestSender.Shown(rehearsal, shownSource, secrets);
        }
        // the credentials go only to the origins they are for, and a signer signs the requests to the source's
        RequestSender.Credentials credentials = new RequestSender.Credentials(origins,
                setup.model().source() == null ? null : setup.model().source().signer(),
                new RequestSigning(SignerProviders.installed(), values,
                        name -> SigningKeys.of(name, setup.credentials())), setup.credentials());
        // the fetchers of providers a run's requests name; a dry run calls none, and answers with the saved response
        RunFetchers fetchers = rehearsal == null
                ? new RunFetchers(FetcherProviders.installed(), setup.configuration(), settings,
                url -> reachable(setup.guard(), origins, url), queries) : null;
        // a journey in a browser, filled in and checked before anything is sent: the origins its browser opens are
        // the operator's, and the topic of one that gives a login its session is encrypted. A journey by requests
        // sends them as a request function's. A dry run refuses a journey before
        StartRun journey = null;
        EntryLimit limit = new EntryLimit(setup.limit(), setup.entryCount());
        if (rehearsal == null && setup.model().functions().get(setup.model().start()) instanceof Journey start) {
            if (start.walk() instanceof ByRequests(var requests, _)) {
                AcceptDefaults defaults = new AcceptDefaults(queries.compiled());
                List<String> accepts = new ArrayList<>();
                for (int i = 0; i < requests.size(); i++) {
                    accepts.add(defaults.of(requests.get(i), i == requests.size() - 1 ? start.steps() : List.of()));
                }
                journey = ApiJourneyRun.of(start, accepts, queries, setup.parameters(), control, writer,
                        setup.committed(), limit, secrets.in(start.id()));
            } else {
                journey = JourneyRun.of(setup.model(), start, source, setup.configuration(), values,
                        setup.parameters(), settings, fetchers, logins, origins, setup.credentials(), control,
                        setup.guard()::checkName);
            }
        }
        // every attempt of the run passes the limiter of its host, with what the text says of the host. A dry run sends
        // nothing, and waits for nothing: it is given the rules, or why they cannot be had, to show. Made last, after
        // what can refuse the run, so a run that never starts never joins a host (it would hold its caps there for good)
        RunLimits limits = RunLimits.NONE;
        if (rehearsal == null) {
            limits = RunLimits.of(setup.limiters(), hostRules, settings.places(), settings.limits(),
                    new LimitEvents(events));
            if (fetchers != null) {
                // the requests a fetcher makes of its own wait for the limiter of their hosts, as the run's do
                fetchers.limitedBy(limits);
            }
        } else {
            rehearsal.hostRules(hostRules, refused);
        }
        RequestSender sender = new RequestSender(setup.client(), settings, source, setup.model().sourceHeaders(),
                setup.parameters(), setup.workerHeaders(), values, bodies, queries, logins, credentials, events, shown,
                limits, fetchers, setup.guard(), secrets);
        ItemFanOut items = new ItemFanOut(queries, writer, setup.committed(), limit, new Places(settings.places()),
                events, settings.batch());
        CrawlLoop crawling = null;
        if (plan != null) {
            String login = plan.crawl().login();
            crawling = new CrawlLoop(plan, sender, writer, setup.committed(), limits, limit, events, control,
                    settings.places(), setup.debug(), url -> login != null && origins.forLogin(login, url), queries,
                    setup.clock());
        }
        // a connector's walk, the one function of its specification; a dry run refuses a connector before
        WalkLoop walk = null;
        if (rehearsal == null && setup.model().functions().get(setup.model().start()) instanceof Connector connector) {
            ConnectorProviders connectors = ConnectorProviders.installed();
            ConnectorProvider provider = connectors.find(connector.feature()).orElseThrow(() ->
                    new RunFailedException("The connector " + connector.feature() + " is not installed"));
            Set<String> codes = new HashSet<>();
            connectors.grammar(connector.feature()).ifPresent(grammar -> grammar.codes()
                    .forEach(code -> codes.add(code.code())));
            walk = new WalkLoop(connector, provider, codes, writer, setup.committed(), limit, control,
                    settings.places(), values, setup.parameters(), setup.configuration(), secrets.masking(),
                    settings.maxBodyBytes(), setup.contentStore().limits());
        }
        Functions functions = new Functions(setup.model().functions(), sender, queries, values, items, writer,
                setup.committed(), new Processes(setup.processors()), secrets, events, control,
                setup.readAhead(), setup.debug(), rehearsal,
                Stream.of(journey, crawling, walk).filter(Objects::nonNull).toList(), setup.given(), setup.clock());
        return new Parts(logins, functions, secrets, fetchers, limits, credentials.signing(), crawling);
    }

    // whether a request a fetcher of a provider makes of its own may go to a URL: an http or https URL whose host the
    // guard lets through, as it lets a hop of dc's own through (a host the text writes passes unless it is a metadata
    // address)
    private static boolean reachable(AddressGuard guard, Origins origins, URI url) {
        String scheme = url.getScheme() == null ? "" : url.getScheme().toLowerCase(Locale.ROOT);
        if (!scheme.equals("http") && !scheme.equals("https")) {
            return false;
        }
        String text = url.toString();
        try {
            guard.check(text, origins.named(text));
            return true;
        } catch (AddressGuard.AddressRefusedException _) {
            return false;
        }
    }

    // what a text says of each host a run may reach: the source's limits block for the host of its URL, and each limits
    // for block for the host of its origin, filled in from the specification's parameters, once. A host the run never
    // sends to joins no gate, so what the text says of it never limits it. Throws an RunFailedException when an origin
    // of a limits for block, filled in, is not an origin, is for the host of the source's URL, or for the host of
    // another such block
    private static Map<String, HostRules> rules(Source source, String url, Values values,
                                                Map<String, Object> parameters) {
        if (source == null) {
            return Map.of();
        }
        Map<String, HostRules> rules = new LinkedHashMap<>();
        String own = RunLimits.host(url);
        if (own != null && source.limits() != null) {
            rules.put(own, rules(source.limits()));
        }
        for (int i = 0; i < source.limitsFor().size(); i++) {
            LimitsFor limits = source.limitsFor().get(i);
            String what = "The limits for block " + (i + 1) + " of the source";
            String filled = values.fillPublic(limits.origin(), parameters, "source.limitsFor[" + i + "].origin");
            if (!Origin.isOrigin(filled)) {
                throw new RunFailedException(what + " is for what is not an origin: http:// or https://, a host and"
                        + " an optional port, with no path, query or fragment");
            }
            String host = Origin.of(filled).host();
            if (host.equals(own)) {
                throw new RunFailedException(what + " is for the host of the source's URL, whose limits are the"
                        + " source's own limits block");
            }
            if (rules.putIfAbsent(host, rules(limits.limits())) != null) {
                throw new RunFailedException(what + " is for the host of another limits for block: a host has one"
                        + " block of limits");
            }
        }
        return rules;
    }

    /**
     * The limits that would hold for the host of a request if a run sent it now ({@link HostLimiters#preview}): what
     * the text says of the host, as a dry run filled it in ({@link Rehearsal.Outcome#hostRules()}), with the places of
     * a run of the configuration. Nothing is filled in again.
     *
     * @param rules         what the text says of each host, by host
     * @param configuration the configuration a run reads its places from
     * @param masking       what decides that a value is secret
     * @param url           the URL of the request, filled in
     * @param registry      the registry of the hosts
     * @return the limits, or {@code null} when the URL has no host
     */
    static HostPreview preview(Map<String, HostRules> rules, ConfigurationMap configuration, Masking masking,
                                      String url, HostLimiters registry) {
        String host = RunLimits.host(url);
        if (host == null) {
            return null;
        }
        return registry.preview(host, rules.getOrDefault(host, HostRules.NONE),
                Settings.of(configuration, masking).places());
    }

    // the rules of the hosts of a crawl's scope: what the text says of a host, or else the crawl's defaults, at most
    // data.collector.limits.crawl-default.at-once at once, a start every .spacing, starting with one
    private static Map<String, HostRules> crawlDefaults(Map<String, HostRules> said, Set<String> hosts,
                                                        CrawlSettings settings) {
        Map<String, HostRules> rules = new LinkedHashMap<>(said);
        for (String host : hosts) {
            rules.putIfAbsent(host, new HostRules(new Caps(settings.defaultAtOnce(), settings.defaultSpacing(), null,
                    null), 1, Signals.NONE));
        }
        return rules;
    }

    // a block of limits as the rules of its host: its caps, its start, its signals, its budgets and its costs
    private static HostRules rules(Limits limits) {
        Rate rate = limits.rate();
        Duration spacing = rate == null ? null
                : Duration.ofNanos(rate.per().getDuration().toNanos() / rate.requests());
        Signals signals = new Signals(Set.copyOf(limits.busyWhen()), Set.copyOf(limits.blockedWhen()),
                limits.blockedUnder() == null ? 0 : limits.blockedUnder() * 1024L);
        return new HostRules(new Caps(limits.atOnce(), spacing, null, null), limits.startWith(), signals,
                limits.budgets(), limits.costs());
    }

    // the limiter's events, told as the run's
    private record LimitEvents(EngineEvents events) implements HostEvents {

        @Override
        public void limitChanged(String host, int from, int to, String why) {
            events.limitChanged(host, from, to, why);
        }

        @Override
        public void limitWindowEnded(String host, LimitWindow window) {
            events.limitWindowEnded(host, window);
        }

        @Override
        public void hostPaused(String host, Duration wait, String why) {
            events.hostPaused(host, wait, why);
        }

        @Override
        public void hostBudgetWaited(String host, Duration wait, String what) {
            events.hostBudgetWaited(host, wait, what);
        }

        @Override
        public void hostBudgetEnded(String host, String what) {
            events.hostBudgetEnded(host, what);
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
