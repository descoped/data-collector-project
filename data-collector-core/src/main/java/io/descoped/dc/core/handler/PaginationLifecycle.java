package io.descoped.dc.core.handler;

import io.descoped.dc.api.PageContext;
import io.descoped.dc.api.PositionObserver;
import io.descoped.dc.api.Termination;
import io.descoped.dc.api.TerminationException;
import io.descoped.dc.api.content.ContentStore;
import io.descoped.dc.api.content.PageDocument;
import io.descoped.dc.api.context.ExecutionContext;
import io.descoped.dc.api.observer.NodeEvent;
import io.descoped.dc.core.executor.CommittedPositions;
import io.descoped.dc.core.executor.FixedThreadPool;
import io.descoped.dc.core.health.HealthWorkerMonitor;
import io.descoped.dc.core.observer.EngineObservers;
import io.descoped.dc.api.ConfigurationMap;
import io.descoped.dc.api.security.Masking;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.concurrent.BlockingDeque;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.LinkedBlockingDeque;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Collectors;

class PaginationLifecycle {

    private static final Logger LOG = LoggerFactory.getLogger(PaginationLifecycle.class);

    private final int prefetchThreshold;
    private final PaginateHandler paginateHandler;
    private final BlockingDeque<CompletableFuture<ExecutionContext>> pageFutures = new LinkedBlockingDeque<>();
    private final AtomicReference<CompletableFuture<ExecutionContext>> lastPageFuture = new AtomicReference<>();

    PaginationLifecycle(int prefetchThreshold, PaginateHandler paginateHandler) {
        this.prefetchThreshold = prefetchThreshold;
        this.paginateHandler = paginateHandler;
    }

    private Runnable prefetchUntilConditionSatisfiedOrEndOfStream(FixedThreadPool threadPool) {
        return () -> lastPageFuture.get().thenAccept(output -> {

            PageContext pageContext = output.state(PageContext.class);

            boolean done = evaluateUntilCondition(pageContext);
            if (done) {
                LOG.warn("EndOfStream condition is satisfied!");
                pageContext.setEndOfStream(true);
            }

            String logNextReturnVariables = pageContext.nextPositionMap().entrySet().stream().map(entry -> String.format("%s=%s", entry.getKey(), entry.getValue())).collect(Collectors.joining(", "));

            if (pageContext.isEndOfStream()) {
                if (LOG.isTraceEnabled()) {
                    LOG.trace("EOS Prefetching... {}", logNextReturnVariables);
                }
                return; // do not pre-fetch
            } else {
                if (LOG.isTraceEnabled()) {
                    LOG.trace("Prefetching... {}", logNextReturnVariables);
                }
            }

            startPage(ExecutionContext.of(output), threadPool);
            LOG.trace("Added prefetch: {}", logNextReturnVariables);
        });
    }

    // records the page as the last page, and queues it, before it can run: a page that runs reports its expected
    // positions, which can start the next prefetch, and that must chain on this page, not on the one before (#75)
    private void startPage(ExecutionContext context, FixedThreadPool threadPool) {
        CompletableFuture<Void> start = new CompletableFuture<>();
        CompletableFuture<ExecutionContext> page = preFetchPage(start, context, threadPool);
        lastPageFuture.set(page);
        pageFutures.add(page);
        start.complete(null);
    }

    private CompletableFuture<ExecutionContext> preFetchPage(CompletableFuture<Void> start, ExecutionContext context, FixedThreadPool threadPool) {
        return start
                .thenApplyAsync(ignored -> {
                    LOG.info("Pre-fetching next-page. Variables: {}", Masking.of(context.services().get(ConfigurationMap.class)).variables(context.variables()));

                    checkTerminationSignal(context.services().get(Termination.class));

                    // increment monitor prefetch count
                    if (context.services().contains(HealthWorkerMonitor.class)) {
                        context.services().get(HealthWorkerMonitor.class).request().incrementPrefetchCount();
                    }
                    EngineObservers.instance().pageStarted(EngineObservers.nodeEvent(context, paginateHandler.node));

                    // get next page
                    ExecutionContext pageContext = ExecutionContext.of(context);
                    ExecutionContext output = paginateHandler.doPage(pageContext);

                    checkTerminationSignal(context.services().get(Termination.class));

                    if (output.state(PageContext.class) == null) {
                        output.state(PageContext.class, PageContext.createEndOfStream());
                    }

                    return output;
                }, threadPool.getExecutor());
    }

    ExecutionContext start(ExecutionContext context) throws InterruptedException {
        FixedThreadPool threadPool = context.services().get(FixedThreadPool.class);
        Termination termination = context.services().get(Termination.class);
        HealthWorkerMonitor monitor = context.services().get(HealthWorkerMonitor.class);

        PrefetchAlgorithm prefetchAlgorithm = new PrefetchAlgorithm(prefetchThreshold, prefetchUntilConditionSatisfiedOrEndOfStream(threadPool), termination, monitor,
                EngineObservers.nodeEvent(context, paginateHandler.node));
        context.state(PositionObserver.class, prefetchAlgorithm.getPositionObserver());

        doStartAsync(context);

        monitorLifecycleUntilLoopConditionIsSatisfied(context, termination, monitor);

        return ExecutionContext.empty();
    }

    private void doStartAsync(ExecutionContext context) {
        startPage(context, context.services().get(FixedThreadPool.class));
    }

    private void monitorLifecycleUntilLoopConditionIsSatisfied(ExecutionContext context, Termination termination, HealthWorkerMonitor monitor) throws InterruptedException {
        boolean done = false;

        do {

            CompletableFuture<ExecutionContext> pageFuture = pageFutures.poll(1, TimeUnit.SECONDS);

            if (pageFuture != null) {
                done = completePage(context, pageFuture, termination, monitor);
            }

        } while (!done);

        LOG.info("Paginate has completed!");
    }

    // true when the page is the end of the stream, or the until condition is satisfied
    private boolean completePage(ExecutionContext context, CompletableFuture<ExecutionContext> pageFuture, Termination termination, HealthWorkerMonitor monitor) {
        checkTerminationSignal(termination);

        ExecutionContext outputContext = pageFuture.join();
        NodeEvent paginate = EngineObservers.nodeEvent(context, paginateHandler.node);
        EngineObservers.instance().pageCompleted(paginate);

        PageContext pageContext = outputContext.state(PageContext.class);

        // the page's entries: when one failed, join throws, and the page is not counted as done
        CompletableFuture.allOf(pageContext.parallelFutures().toArray(new CompletableFuture<?>[0])).join();
        // decrement monitor prefetch count
        if (monitor != null) {
            monitor.request().decrementPrefetchCount();
        }
        EngineObservers.instance().pageEntriesCompleted(paginate);

        commitPage(context, pageContext);

        if (pageContext.isEndOfStream()) {
            LOG.info("Termination page!");

        } else {
            LOG.info("Page completion at: {}", pageContext.expectedPositions().get(pageContext.completionInfo().completedCount().intValue() - 1));
        }

        if (pageContext.isEndOfStream()) {
            return true;
        }

        return evaluateUntilCondition(pageContext);
    }

    // the page is complete: every entry of it, and of the pages before it, is published. It is committed to the page
    // topic now, unless it failed, has no entries, was cut, or is the page an earlier run committed last (#71)
    private void commitPage(ExecutionContext context, PageContext pageContext) {
        PageDocument pageDocument = pageContext.pageDocument();
        if (pageDocument == null || pageContext.isFailure()
                || pageContext.expectedPositions() == null || pageContext.expectedPositions().isEmpty()) {
            return;
        }
        // the iteration limit ends the stream at an entry and fans out none after it: the page is not complete, so a
        // later run fetches it again and writes the rest, as after any other stop
        if (pageContext.isEndOfStream()
                && pageContext.completionInfo().completedCount().get() < pageContext.expectedPositions().size()) {
            return;
        }
        if (context.services().contains(CommittedPositions.class)
                && context.services().get(CommittedPositions.class).isCommittedPage(pageDocument.position())) {
            return;
        }
        pageDocument.commit(context.services().get(ContentStore.class));
    }

    private void checkTerminationSignal(Termination termination) {
        if (termination != null && termination.isTerminated()) {
            throw new TerminationException();
        }
    }

    private boolean evaluateUntilCondition(PageContext pageContext) {
        ExecutionContext conditionContext = ExecutionContext.empty();
        for (String nextPositionVariableName : pageContext.nextPositionVariableNames()) {
            conditionContext.variable(nextPositionVariableName, pageContext.nextPositionMap().get(nextPositionVariableName));
        }
        return Conditions.untilCondition(paginateHandler.step.child("condition"), conditionContext);
    }
}
