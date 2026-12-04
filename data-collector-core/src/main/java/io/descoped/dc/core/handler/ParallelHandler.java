package io.descoped.dc.core.handler;

import io.descoped.dc.api.ConfigurationMap;
import io.descoped.dc.api.PageContext;
import io.descoped.dc.api.Termination;
import io.descoped.dc.api.TerminationException;
import io.descoped.dc.api.context.ExecutionContext;
import io.descoped.dc.api.handler.DocumentParserFeature;
import io.descoped.dc.api.http.BodyHandler;
import io.descoped.dc.api.http.Response;
import io.descoped.dc.api.node.Execute;
import io.descoped.dc.api.node.Parallel;
import io.descoped.dc.api.plan.PlanStep;
import io.descoped.dc.api.security.Masking;
import io.descoped.dc.core.executor.Executor;
import io.descoped.dc.core.executor.FixedThreadPool;
import io.descoped.dc.core.executor.WorkerTasks;
import io.descoped.dc.core.observer.EngineObservers;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.FileInputStream;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;

/**
 * Executes a {@code Parallel} node: splits the response into page entries with the node's split query (by tokens from
 * the file the body was written to, when the response has a body handler), evaluates the node's variables on each
 * entry, and executes the node's steps for each entry on the worker's thread pool. It returns the page context with
 * the futures of the entries.
 */
public class ParallelHandler extends AbstractNodeHandler<Parallel> {

    private static final Logger LOG = LoggerFactory.getLogger(ParallelHandler.class);
    /**
     * The name of the state that limits a run: the count adds one for each page and one for each entry fanned out, and
     * once it has reached the limit, the stream ends before the next entry. The page it ends in is not committed.
     */
    public static final String MAX_NUMBER_OF_ITERATIONS = "MAX_NUMBER_OF_ITERATIONS";
    static final String ADD_BODY_CONTENT = "ADD_BODY_CONTENT";
    private static final String SPLIT_QUERY = "splitQuery";

    /**
     * The counters of a worker's parallel nodes, one per worker, in its services (#66).
     */
    public static final class Counters {

        /**
         * The pages and entries handled, counted while the {@link #MAX_NUMBER_OF_ITERATIONS} state is set; -1 before
         * counting starts.
         */
        final AtomicLong countNumberOfIterations = new AtomicLong(-1);
        // the pages fanned out with a queue buffer, for its log
        final AtomicLong pageCounter = new AtomicLong(-1);

        /**
         * Creates the counters of a worker.
         */
        public Counters() {
            // both start at -1
        }

        /**
         * Resets the number of entries handled, so that the worker can run again.
         */
        public void resetNumberOfIterations() {
            countNumberOfIterations.set(-1);
        }
    }

    // a handler run without a worker gets fresh counters on each call: only a worker sets MAX_NUMBER_OF_ITERATIONS, so
    // without one there is no limit to count against
    private static Counters counters(ExecutionContext input) {
        return input.services().contains(Counters.class) ? input.services().get(Counters.class) : new Counters();
    }

    /**
     * Creates the handler of a plan step.
     *
     * @param step the step to execute, whose node is of the handler's type
     */
    public ParallelHandler(PlanStep step) {
        super(step);
    }

    private PageContext buildPageContext(ExecutionContext input) {
        PageContext.Builder pageContextBuilder = input.state(PageContext.Builder.class);
        input.releaseState(PageContext.Builder.class);
        return pageContextBuilder.build();
    }

    @Override
    public ExecutionContext execute(ExecutionContext input) {
        super.execute(input);
        Response response = input.state(Response.class);

        Counters counters = counters(input);
        if (input.state(MAX_NUMBER_OF_ITERATIONS) != null) {
            counters.countNumberOfIterations.incrementAndGet();
        }

        FixedThreadPool threadPool = input.services().get(FixedThreadPool.class);

        PageContext pageContext = buildPageContext(input);

        DocumentParserFeature parser = Queries.parserFor(node.splitQuery().getClass());

        ConfigurationMap configurationMap = input.services().get(ConfigurationMap.class);
        int queueBufferThreshold = configurationMap.contains("data.collector.parallel.queueBuffer.threshold") ?
                Integer.parseInt(configurationMap.get("data.collector.parallel.queueBuffer.threshold")) : -1;
        LOG.info("Parallel Queue Buffer Threshold: {}", queueBufferThreshold);
        if (queueBufferThreshold > -1) counters.pageCounter.incrementAndGet();

        if (response.bodyHandler().isPresent()) {
            fanOutTokenized(input, response, pageContext, parser, threadPool);
        } else if (queueBufferThreshold > -1) {
            fanOutBuffered(input, response, pageContext, parser, threadPool, queueBufferThreshold);
        } else {
            fanOutByQuery(input, response, pageContext, parser, threadPool);
        }

        return ExecutionContext.empty().state(PageContext.class, pageContext);
    }

    private void fanOutTokenized(ExecutionContext input, Response response, PageContext pageContext, DocumentParserFeature parser, FixedThreadPool threadPool) {
        // split using sequential token deserializer
        List<CompletableFuture<ExecutionContext>> parallelFutures = new ArrayList<>();
        AtomicLong counter = new AtomicLong();
        AtomicBoolean cancelLoop = new AtomicBoolean();
        doTokenizerQuery(response, pageEntryDocument -> {
            Consumer<Boolean> cancelCallback = test -> cancelLoop.compareAndSet(false, test);
            CompletableFuture<ExecutionContext> parallelFuture = CompletableFuture
                    .supplyAsync(handlePageEntryDocument(input, pageContext, parser, threadPool, pageEntryDocument, cancelCallback)::join, threadPool.getExecutor());

            if (cancelLoop.get()) {
                return;
            }

            parallelFutures.add(parallelFuture);

            if (counter.incrementAndGet() % 1000 == 0) {
                LOG.warn("Wait for buffered futures to complete");
                CompletableFuture.allOf(parallelFutures.toArray(new CompletableFuture<?>[0]))
                        .thenApply(v -> {
                            parallelFutures.clear();
                            return v;
                        })
                        .join();
            }

            if (counter.get() % 50000 == 0) {
                LOG.trace("Parallel count: {}", counter.get());
            }
        });
        LOG.info("Parallel count: {}", counter.get());

        LOG.warn("Wait for ALL buffered futures to complete");
        CompletableFuture.allOf(parallelFutures.toArray(new CompletableFuture<?>[0]))
                .thenApply(v -> {
                    parallelFutures.clear();
                    return v;
                })
                .join();
    }

    private void fanOutBuffered(ExecutionContext input, Response response, PageContext pageContext, DocumentParserFeature parser, FixedThreadPool threadPool, int queueBufferThreshold) {
        List<CompletableFuture<ExecutionContext>> parallelFutures = new ArrayList<>();
        AtomicLong counter = new AtomicLong();
        AtomicBoolean cancelLoop = new AtomicBoolean();

        List<?> pageList = Queries.from(input, step.child(SPLIT_QUERY)).evaluateList(response.body());
        for (Object pageEntryDocument : pageList) {
            Consumer<Boolean> cancelCallback = test -> cancelLoop.compareAndSet(false, test);
            CompletableFuture<ExecutionContext> parallelFuture = CompletableFuture
                    .supplyAsync(handlePageEntryDocument(input, pageContext, parser, threadPool, pageEntryDocument, cancelCallback)::join, threadPool.getExecutor());

            if (cancelLoop.get()) {
                break;
            }

            parallelFutures.add(parallelFuture);

            if (counter.incrementAndGet() % queueBufferThreshold == 0) {
                LOG.warn("Wait for buffered futures to complete at: {} / {}", counters(input).pageCounter.get(), counter.get());
                CompletableFuture.allOf(parallelFutures.toArray(new CompletableFuture<?>[0]))
                        .thenApply(v -> {
                            parallelFutures.clear();
                            return v;
                        })
                        .join();
            }

            if (counter.get() % 50000 == 0) {
                LOG.trace("Parallel count: {}", counter.get());
            }
        }
        LOG.info("Parallel count: {}", counter.get());

        // return remaining incomplete futures to PaginationLifecycle
        parallelFutures.forEach(pageContext::addFuture);
    }

    private void fanOutByQuery(ExecutionContext input, Response response, PageContext pageContext, DocumentParserFeature parser, FixedThreadPool threadPool) {
        // split by query
        List<?> pageList = Queries.from(input, step.child(SPLIT_QUERY)).evaluateList(response.body());
        for (Object pageEntryDocument : pageList) {
            CompletableFuture<ExecutionContext> parallelFuture = handlePageEntryDocument(input, pageContext, parser, threadPool, pageEntryDocument, test -> {
            });
            if (parallelFuture == null) {
                break;
            }
            pageContext.addFuture(parallelFuture);
        }
    }

    // return null will break callee loop
    CompletableFuture<ExecutionContext> handlePageEntryDocument(ExecutionContext input,
                                                                PageContext pageContext,
                                                                DocumentParserFeature parser,
                                                                FixedThreadPool threadPool,
                                                                Object pageEntryDocument,
                                                                Consumer<Boolean> cancelCallback) {

        if (input.state(MAX_NUMBER_OF_ITERATIONS) != null) {
            long maxNumberOfIterations = Long.parseLong(input.state(MAX_NUMBER_OF_ITERATIONS).toString());
            if (counters(input).countNumberOfIterations.get() >= maxNumberOfIterations) {
                pageContext.setEndOfStream(true);
                cancelCallback.accept(true);
                return CompletableFuture.completedFuture(ExecutionContext.empty());
            }
        }

        byte[] serializedItem = parser.serialize(pageEntryDocument);

        /*
         * Resolve variables
         */
        node.variables().forEach((variableKey, variableQuery) -> {
            try {
                String value = Queries.from(input, step.child("variables", variableKey)).evaluateStringLiteral(pageEntryDocument);
                input.variable(variableKey, value);
            } catch (RuntimeException e) {
                LOG.error("Error evaluating variable: {} => {} in document of {}", variableKey, variableQuery, Masking.body(serializedItem, (String) null));
                throw e;
            } catch (Exception e) {
                LOG.error("Error evaluating variable: {} => {} in document of {}", variableKey, variableQuery, Masking.body(serializedItem, (String) null));
                throw new ParallelException(e);
            }
        });

        /*
         * execute step nodes
         */

        ExecutionContext nodeInput = ExecutionContext.of(input);
        CompletableFuture<ExecutionContext> parallelFuture = createCompletableFuture(input, nodeInput, pageContext, threadPool, pageEntryDocument, serializedItem);

        Counters counters = counters(input);
        if (counters.countNumberOfIterations.get() > -1) {
            counters.countNumberOfIterations.incrementAndGet();
        }

        EngineObservers.instance().entryFannedOut(EngineObservers.nodeEvent(input, node));
        if (input.services().contains(WorkerTasks.class)) {
            input.services().get(WorkerTasks.class).add(parallelFuture);
        }

        cancelCallback.accept(false);
        return parallelFuture;
    }

    CompletableFuture<ExecutionContext> createCompletableFuture(ExecutionContext input,
                                                                ExecutionContext nodeInput,
                                                                PageContext pageContext,
                                                                FixedThreadPool threadPool,
                                                                Object pageEntryDocument,
                                                                byte[] serializedItem) {

        return CompletableFuture
                .supplyAsync(() -> {
                    if (pageContext.isFailure()) {
                        pageContext.setEndOfStream(true);
                        return ExecutionContext.empty();
                    }

                    checkTerminationSignal(input.services().get(Termination.class));

                    ExecutionContext accumulated = ExecutionContext.empty();

                    for (PlanStep child : step.children("steps")) {
                        ExecutionContext stepInput = ExecutionContext.of(nodeInput).merge(accumulated);
                        stepInput.state(PageEntryState.class, new PageEntryState(pageEntryDocument, serializedItem));

                        // set state nestedOperation to true to inform AddContentHandler to buffer response body
                        if (child.node() instanceof Execute) {
                            stepInput.state(ADD_BODY_CONTENT, true);
                        }

                        ExecutionContext stepOutput = Executor.execute(child, stepInput);

                        checkTerminationSignal(input.services().get(Termination.class));

                        accumulated.merge(stepOutput);
                    }

                    pageContext.incrementQueueCount();

                    return accumulated;

                }, threadPool.getExecutor())
                .thenApply(stepOutput -> {
                    if (pageContext.isFailure()) {
                        pageContext.setEndOfStream(true);
                        return stepOutput;
                    }

                    checkTerminationSignal(input.services().get(Termination.class));


                    pageContext.incrementCompletionCount();

                    return stepOutput;

                }).exceptionally(throwable -> {
                    pageContext.failureCause().compareAndSet(null, throwable);
                    if (throwable instanceof RuntimeException runtimeException) {
                        throw runtimeException;
                    }
                    if (throwable instanceof Error error) {
                        throw error;
                    }
                    throw new ParallelException(throwable);
                });
    }

    void doTokenizerQuery(Response response, Consumer<Object> entry) {
        try {
            BodyHandler<Path> fileBodyHandler = response.<Path>bodyHandler().orElseThrow();
            DocumentParserFeature parser = Queries.parserFor(node.splitQuery().getClass());

            try (FileInputStream fis = new FileInputStream(fileBodyHandler.body().toFile())) {
                parser.tokenDeserializer(fis, entry);
            }
        } catch (IOException e) {
            throw new RuntimeException(e);
        }
    }

    private void checkTerminationSignal(Termination termination) {
        if (termination != null && termination.isTerminated()) {
            throw new TerminationException();
        }
    }

}
