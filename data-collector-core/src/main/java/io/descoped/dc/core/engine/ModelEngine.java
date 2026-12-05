package io.descoped.dc.core.engine;

import io.descoped.dc.api.ConfigurationMap;
import io.descoped.dc.api.Processor;
import io.descoped.dc.api.TerminationException;
import io.descoped.dc.api.content.ContentStore;
import io.descoped.dc.api.http.Client;
import io.descoped.dc.api.model.Literal;
import io.descoped.dc.api.model.Paginate;
import io.descoped.dc.api.model.Specification;
import io.descoped.dc.api.security.Masking;
import io.descoped.dc.core.el.CompiledExpression;
import io.descoped.dc.core.el.CompiledTexts;
import io.descoped.dc.core.el.EvaluationException;
import io.descoped.dc.core.el.ValueText;
import io.descoped.dc.core.executor.CommittedPositions;
import io.descoped.dc.core.query.CompiledQueries;
import io.descoped.dc.core.security.CertificateFactory;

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
     * @param texts           the specification's texts, compiled
     * @param queries         the specification's queries, compiled
     * @param certificates    the certificate bundles, or {@code null} when none are loaded
     * @param workerVariables the variables given to the worker, which win over the specification's
     * @param workerHeaders   the headers given to the worker, sent when the specification has none
     * @param workerLimit     the entry limit given to the worker, which wins over the specification's, or {@code null}
     * @param entryCount      the count of the entry limit, kept by the worker over its runs, -1 before it counts
     * @param committed       what an earlier run of the topic committed, read already
     * @param processors      a new processor of a name a {@code process} step gives; it fails for a name the worker
     *                        does not have
     * @param events          what the engine tells about the run
     */
    public record Setup(Specification model, String topic, ContentStore contentStore, Client client,
                        ConfigurationMap configuration, CompiledTexts texts, CompiledQueries queries,
                        CertificateFactory certificates, Map<String, Object> workerVariables,
                        Map<String, List<String>> workerHeaders, Long workerLimit, AtomicLong entryCount,
                        CommittedPositions committed, Function<String, Processor> processors, EngineEvents events) {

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
            Objects.requireNonNull(texts, "texts");
            Objects.requireNonNull(queries, "queries");
            Objects.requireNonNull(workerVariables, "workerVariables");
            Objects.requireNonNull(workerHeaders, "workerHeaders");
            Objects.requireNonNull(entryCount, "entryCount");
            Objects.requireNonNull(committed, "committed");
            Objects.requireNonNull(processors, "processors");
            Objects.requireNonNull(events, "events");
        }

        /**
         * The setup without the worker's entry limit, and its count started again: the specification's limit, if it
         * has one, applies to the next run.
         *
         * @return the setup
         */
        public Setup withoutWorkerLimit() {
            entryCount.set(-1);
            return new Setup(model, topic, contentStore, client, configuration, texts, queries, certificates,
                    workerVariables, workerHeaders, null, entryCount, committed, processors, events);
        }

        /**
         * The setup with other events.
         *
         * @param other what the engine tells about the run
         * @return the setup
         */
        public Setup withEvents(EngineEvents other) {
            return new Setup(model, topic, contentStore, client, configuration, texts, queries, certificates,
                    workerVariables, workerHeaders, workerLimit, entryCount, committed, processors, other);
        }

        // the worker's limit, or else the specification's
        Long entryLimit() {
            return workerLimit != null ? workerLimit : model.entryLimit();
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
     * inside a {@link java.util.concurrent.CompletionException} when a paginate ran. A stop before the run starts
     * stops it at once; a stop after its work ended does nothing.
     */
    public void stop() {
        control.stop();
    }

    /**
     * Runs the specification on the calling thread: evaluates its variables, then runs its start function, and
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
     * ({@link Masking#of(ConfigurationMap)}), and every header a login of the specification gives.
     *
     * @param configuration the configuration
     * @param model         the model of the specification
     * @return the masking
     */
    public static Masking masking(ConfigurationMap configuration, Specification model) {
        return Masking.of(configuration).withSecretHeaders(Logins.headerNames(model.logins()));
    }

    // the run's work: its variables, which the logins see too, then its start function
    private void work() {
        Parts parts = parts(null);
        Map<String, Object> variables = variables(parts.expressions());
        parts.logins().runVariables(variables);
        parts.functions().start(setup.model().start(), Frame.start(variables));
    }

    /**
     * Runs one request function of the specification on the calling thread, as a dry run: the specification's
     * variables are evaluated, then the function runs with its steps, as one page, and every call it makes is told and
     * not followed ({@link Rehearsal}). When a paginate calls the function as its page, the function runs as that
     * paginate's page, with its cursor, found as the paginate finds the cursor of its first page unless the
     * variables give the cursor's alias, and its {@code until} is evaluated on the page's {@code next} values. What
     * the client and the content store of the setup are given is the caller's to record: a dry run gives a client
     * that sends nothing and a store that keeps nothing.
     *
     * @param function the id of a request function of the specification
     * @return what the steps did; a failure of a step is in it, with what the steps did before it
     */
    public Rehearsal.Outcome rehearse(String function) {
        Rehearsal rehearsal = new Rehearsal();
        Parts parts = parts(rehearsal);
        Paginate paginate = paginateOf(function);
        Page page = null;
        Boolean until = null;
        String kept = null;
        try {
            Map<String, Object> variables = variables(parts.expressions());
            if (paginate == null) {
                page = new Page(variables, null, false, rehearsal);
                parts.functions().alone(function, variables, page);
            } else {
                String alias = paginate.cursor().alias();
                Object cursor = setup.workerVariables().containsKey(alias) ? setup.workerVariables().get(alias)
                        : PageLoop.cursor(paginate, variables);
                page = new Page(variables, cursor, paginate.keepPages(), rehearsal);
                Map<String, Object> pageVariables = new LinkedHashMap<>(variables);
                pageVariables.put(alias, cursor);
                parts.functions().page(paginate.page(), pageVariables, null, null, Frame.start(variables), page);
                if (PageLoop.isKept(page, setup.committed())) {
                    kept = ValueText.of(page.cursor());
                }
                if (!page.isEndOfStream()) {
                    until = PageLoop.until(paginate, page.next(), parts.expressions());
                }
            }
            return rehearsal.outcome(page, until, kept, null);
        } catch (RuntimeException e) {
            return rehearsal.outcome(page, until, kept, e);
        }
    }

    // the first paginate, in the order of the model, that calls the function as its page, or null
    private Paginate paginateOf(String function) {
        return setup.model().functions().values().stream()
                .filter(Paginate.class::isInstance)
                .map(Paginate.class::cast)
                .filter(paginate -> paginate.page().target().equals(function))
                .findFirst()
                .orElse(null);
    }

    // what runs the functions of the run, or of a dry run
    private record Parts(Expressions expressions, Logins logins, Functions functions) {
    }

    private Parts parts(Rehearsal rehearsal) {
        EngineEvents events = setup.events();
        Expressions expressions = new Expressions(setup.texts(), setup.configuration(), setup.topic(),
                setup.contentStore(), events);
        Settings settings = Settings.of(setup.configuration(), Logins.headerNames(setup.model().logins()));
        QueryRunner queries = new QueryRunner(setup.queries(), expressions);
        Logins logins = new Logins(setup.model().logins(), queries, expressions, rehearsal != null);
        StreamWriter writer = new StreamWriter(setup.contentStore(), setup.topic(), setup.committed(), events,
                control);
        GrantSigner signer = new GrantSigner(setup.certificates(), expressions);
        RequestSender sender = new RequestSender(setup.client(), settings, setup.model().headers(),
                setup.workerHeaders(), expressions, new RequestBodies(setup.model().identities(), expressions, signer),
                queries, logins, events);
        ItemFanOut items = new ItemFanOut(queries, writer, setup.committed(),
                new EntryLimit(setup.entryLimit(), setup.entryCount()), new Places(settings.places()), events,
                settings.batch());
        Functions functions = new Functions(setup.model().functions(), sender, queries, expressions, items, writer,
                setup.committed(), new Processes(setup.processors()), settings.masking(), events, control, rehearsal);
        return new Parts(expressions, logins, functions);
    }

    // the specification's variables, each evaluated once, in the written order, a later one reading an earlier one;
    // a variable given to the worker wins and is never evaluated. A text with an expression is the value of its first
    // expression, with its type; a literal is its number or boolean; a text without an expression stays as it is
    private Map<String, Object> variables(Expressions expressions) {
        Map<String, Object> variables = new LinkedHashMap<>();
        setup.model().variables().forEach((name, value) -> variables.put(name,
                value instanceof Literal literal ? literal.value() : Expressions.text(value)));
        variables.putAll(setup.workerVariables());
        setup.model().variables().forEach((name, value) -> {
            String text = Expressions.text(value);
            if (!setup.workerVariables().containsKey(name) && text != null && !(value instanceof Literal)) {
                CompiledExpression expression = expressions.expression(text);
                if (expression.isExpression()) {
                    variables.put(name, evaluate(name, expression, expressions, variables));
                }
            }
        });
        return variables;
    }

    private static Object evaluate(String name, CompiledExpression expression, Expressions expressions,
                                   Map<String, Object> variables) {
        try {
            return expression.value(expressions.scope(variables));
        } catch (RuntimeException e) {
            throw new EvaluationException("The specification's variable '" + name
                    + "' could not be evaluated when the run started", e);
        }
    }
}
