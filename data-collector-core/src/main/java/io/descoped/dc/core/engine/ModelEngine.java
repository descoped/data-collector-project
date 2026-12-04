package io.descoped.dc.core.engine;

import io.descoped.dc.api.ConfigurationMap;
import io.descoped.dc.api.TerminationException;
import io.descoped.dc.api.content.ContentStore;
import io.descoped.dc.api.http.Client;
import io.descoped.dc.api.model.Specification;
import io.descoped.dc.core.el.CompiledExpression;
import io.descoped.dc.core.el.CompiledTexts;
import io.descoped.dc.core.el.EvaluationException;
import io.descoped.dc.core.executor.CommittedPositions;
import io.descoped.dc.core.query.CompiledQueries;
import io.descoped.dc.core.security.CertificateFactory;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicLong;

/**
 * The engine that runs the model of a specification directly. A worker built from a model runs on it when the
 * development switch {@code dc.engine} is {@code model}; the worker keeps everything around the run (its observers,
 * its topics, what an earlier run committed) and calls {@link #run()}.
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
     */
    public record Setup(Specification model, String topic, ContentStore contentStore, Client client,
                        ConfigurationMap configuration, CompiledTexts texts, CompiledQueries queries,
                        CertificateFactory certificates, Map<String, Object> workerVariables,
                        Map<String, List<String>> workerHeaders, Long workerLimit, AtomicLong entryCount,
                        CommittedPositions committed) {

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
                    workerVariables, workerHeaders, null, entryCount, committed);
        }

        // the worker's limit, or else the specification's
        Long entryLimit() {
            return workerLimit != null ? workerLimit : model.entryLimit();
        }
    }

    private final Setup setup;
    private final RunControl control = new RunControl();
    private final EngineEvents events = EngineEvents.NONE;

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
        events.runStarted();
        Throwable failure = null;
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
            failure = new RuntimeException(e);
            throw (RuntimeException) failure;
        } catch (RuntimeException | Error e) {
            failure = e;
            throw e;
        } finally {
            events.runEnded(failure);
        }
    }

    // the run's work: its variables, then its start function
    private void work() {
        Expressions expressions = new Expressions(setup.texts(), setup.configuration(), setup.topic(),
                setup.contentStore(), events);
        Settings settings = Settings.of(setup.configuration());
        QueryRunner queries = new QueryRunner(setup.queries(), expressions);
        StreamWriter writer = new StreamWriter(setup.contentStore(), setup.topic(), setup.committed());
        GrantSigner signer = new GrantSigner(setup.certificates(), expressions);
        RequestSender sender = new RequestSender(setup.client(), settings, setup.model().headers(),
                setup.workerHeaders(), expressions, new RequestBodies(setup.model().identities(), expressions, signer),
                queries, events);
        ItemFanOut items = new ItemFanOut(queries, writer, setup.committed(),
                new EntryLimit(setup.entryLimit(), setup.entryCount()), new Places(settings.places()), events,
                settings.batch());
        Functions functions = new Functions(setup.model().functions(), sender, queries, expressions, items, writer,
                setup.committed(), settings.masking(), events, control);
        functions.start(setup.model().start(), Frame.start(variables(expressions)));
    }

    // the specification's variables, each evaluated once, in the written order, a later one reading an earlier one;
    // a variable given to the worker wins and is never evaluated. A text with an expression is the value of its first
    // expression, with its type; a text without one stays as it is
    private Map<String, Object> variables(Expressions expressions) {
        Map<String, Object> variables = new LinkedHashMap<>();
        setup.model().variables().forEach((name, value) -> variables.put(name, Expressions.text(value)));
        variables.putAll(setup.workerVariables());
        setup.model().variables().forEach((name, value) -> {
            String text = Expressions.text(value);
            if (!setup.workerVariables().containsKey(name) && text != null) {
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
