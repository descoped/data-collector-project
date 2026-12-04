package io.descoped.dc.core.handler;

import io.descoped.dc.api.PositionObserver;
import io.descoped.dc.api.content.ContentStore;
import io.descoped.dc.api.context.ExecutionContext;
import io.descoped.dc.api.node.Publish;
import io.descoped.dc.api.plan.PlanStep;
import io.descoped.dc.core.el.CompiledTexts;
import io.descoped.dc.core.el.ExpressionScope;
import io.descoped.dc.core.executor.BufferedReordering;
import io.descoped.dc.core.executor.CommittedPositions;
import io.descoped.dc.core.health.HealthWorkerMonitor;
import io.descoped.dc.core.observer.EngineObservers;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * Executes a {@code Publish} node: when the content store holds content for the evaluated position, it marks the
 * position completed and publishes, in order, the positions that the reordering buffer releases, then reports them
 * to the position observer and the health monitor.
 */
public class PublishHandler extends AbstractNodeHandler<Publish> {

    private static final Logger LOG = LoggerFactory.getLogger(PublishHandler.class);

    /**
     * Creates the handler of a plan step.
     *
     * @param step the step to execute, whose node is of the handler's type
     */
    public PublishHandler(PlanStep step) {
        super(step);
    }

    @Override
    public ExecutionContext execute(ExecutionContext input) {
        super.execute(input);
        String positionValue = CompiledTexts.of(input).expression(text(node.positionVariableExpression()))
                .string(ExpressionScope.of(input));

        @SuppressWarnings("unchecked") // the service is kept by its raw class
        BufferedReordering<String> bufferedReordering = input.services().get(BufferedReordering.class);

        ContentStore contentStore = input.services().get(ContentStore.class);
        String topicName = topic(input);
        if (topicName == null) {
            throw new IllegalStateException("Unable to resolve topic!");
        }
        Set<String> contentKeys = contentStore.contentKeys(topicName, positionValue);

        HealthWorkerMonitor monitor = input.services().get(HealthWorkerMonitor.class);
        CommittedPositions committedPositions = input.services().contains(CommittedPositions.class)
                ? input.services().get(CommittedPositions.class) : null;

        if (!contentKeys.isEmpty()) {
            contentStore.lock(topicName);
            try {
                bufferedReordering.addCompleted(positionValue, orderedPositions -> {
                    if (monitor != null && monitor.contentStream().hasNotSetStartPosition()) {
                        monitor.contentStream().setStartPosition(orderedPositions.get(0));
                    }
                    commit(contentStore, topicName, orderedPositions, committedPositions);
                    released(input, monitor, orderedPositions, contentKeys);
                    EngineObservers.instance().positionsReleased(
                            EngineObservers.positionEvent(input, topicName, orderedPositions.getFirst()),
                            EngineObservers.positionEvent(input, topicName, orderedPositions.getLast()));
                });
            } finally {
                contentStore.unlock(topicName);
            }
        }

        return ExecutionContext.empty();
    }


    // the log, the pagination's position observer and the health monitor after a release
    private static void released(ExecutionContext input, HealthWorkerMonitor monitor, List<String> orderedPositions, Set<String> contentKeys) {
        if (LOG.isInfoEnabled()) {
            LOG.info("Reordered sequence: [{}] with content [{}]",
                    String.join(",", orderedPositions),
                    String.join(",", contentKeys)
            );
        }
        PositionObserver positionObserver = input.state(PositionObserver.class);
        // only avail in scope if coming from paginate
        if (positionObserver != null) {
            positionObserver.completed(orderedPositions.size());
        }
        if (monitor != null) {
            monitor.contentStream().setLastPosition(orderedPositions.get(orderedPositions.size() - 1));
        }
    }

    // publishes released positions; one an earlier run committed is completed without being written again (#71)
    private static void commit(ContentStore contentStore, String topicName, List<String> orderedPositions, CommittedPositions committedPositions) {
        List<String> toPublish = new ArrayList<>(orderedPositions.size());
        List<String> committed = new ArrayList<>();
        for (String orderedPosition : orderedPositions) {
            (committedPositions != null && committedPositions.take(orderedPosition) ? committed : toPublish).add(orderedPosition);
        }
        if (!committed.isEmpty()) {
            contentStore.discard(topicName, committed.toArray(new String[0]));
        }
        if (!toPublish.isEmpty()) {
            contentStore.publish(topicName, toPublish.toArray(new String[0]));
        }
    }
}
