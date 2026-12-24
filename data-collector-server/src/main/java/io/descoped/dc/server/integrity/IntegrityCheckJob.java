package io.descoped.dc.server.integrity;

import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.descoped.config.DynamicConfiguration;
import io.descoped.dc.api.content.ContentStore;
import io.descoped.dc.api.content.ContentStream;
import io.descoped.dc.api.content.ContentStreamBuffer;
import io.descoped.dc.api.content.ContentStreamConsumer;
import io.descoped.dc.api.ids.TimeOrderedIds;
import io.descoped.dc.api.configuration.ConfigurationDuration;
import io.descoped.dc.server.PrettyJson;
import io.descoped.dc.server.content.ContentStoreComponent;
import io.descoped.dc.server.db.SequenceKey;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.function.Predicate;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Checks a topic for duplicate positions: indexes every message, then writes a summary and a report.
 */
public class IntegrityCheckJob {

    /**
     * The setting of how long the check waits for the next message of a topic before it ends, an ISO-8601 duration.
     */
    public static final String TIMEOUT = "data.collector.integrity-check.timeout";

    private static final Logger LOG = LoggerFactory.getLogger(IntegrityCheckJob.class);

    private final DynamicConfiguration configuration;
    private final ContentStore contentStore;
    private final IntegrityCheckIndex index;
    private final IntegrityCheckJobSummary summary;
    private final AtomicBoolean terminated = new AtomicBoolean(false);

    /**
     * How long the check waits for the next message of a topic before it ends ({@value #TIMEOUT}).
     *
     * @param configuration the configuration
     * @return the time, 15 seconds when it is not set
     * @throws IllegalArgumentException when it is not an ISO-8601 duration of zero or more; the message names the key
     */
    public static Duration timeout(DynamicConfiguration configuration) {
        return ConfigurationDuration.read(TIMEOUT, configuration.find(TIMEOUT).orElse(null), Duration.ofSeconds(15));
    }

    /**
     * Creates the job.
     *
     * @param configuration the configuration
     * @param contentStoreComponent the content store
     * @param index                 the index the job writes
     * @param summary               the summary the job counts in
     */
    public IntegrityCheckJob(DynamicConfiguration configuration, ContentStoreComponent contentStoreComponent, IntegrityCheckIndex index, IntegrityCheckJobSummary summary) {
        this.configuration = configuration;
        this.contentStore = contentStoreComponent.getDelegate();
        this.index = index;
        this.summary = summary;
    }

    /**
     * Indexes every message of a topic.
     *
     * @param topic the topic
     */
    public void consume(String topic) {
        summary.setStarted();
        summary.setTopic(topic);
        ContentStream contentStream = contentStore.contentStream();
        // the check ends at the topic's last message, found by its id: its position may also occur earlier in the topic,
        // as a duplicate, and ending at the first message of that position left the rest of the topic unchecked (#60)
        ContentStreamBuffer lastMessage = contentStream.lastMessage(topic);
        String lastPosition = lastMessage != null ? lastMessage.position() : contentStore.lastPosition(topic);
        summary.setLastPosition(lastPosition);
        Predicate<ContentStreamBuffer> isLastMessage = lastMessage != null
                ? buffer -> lastMessage.id().equals(buffer.id())
                // a store that keeps nothing (the rawdata client's provider discard) has no last message: the last position, as in 2.x
                : buffer -> lastPosition != null && lastPosition.equals(buffer.position());
        try (ContentStreamConsumer consumer = contentStream.consumer(topic)) {
            ContentStreamBuffer buffer;
            ContentStreamBuffer peekBuffer = null;
            boolean test = true;
            int timeout = (int) Math.min(Integer.MAX_VALUE, timeout(configuration).toMillis());
            Exception failure = null;
            try {
                LOG.info("Check integrity for topic: {}", topic);
                while (!terminated.get() && (buffer = consumer.receive(timeout, TimeUnit.MILLISECONDS)) != null) {
                    peekBuffer = buffer;
                    summary.setCurrentPosition(buffer.position());
                    summary.incrementPositionCount();

                    if (test) {
                        summary.setFirstPosition(buffer.position());
                        test = false;
                    }

                    index.writeSequence(buffer.id(), buffer.position());

                    if (isLastMessage.test(buffer)) {
                        LOG.info("Reached end of stream for topic: {}", topic);
                        break;
                    }
                }

                LOG.info("Exited stream consumer for topic: {}", topic);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                failure = e;
            } catch (Exception e) {
                failure = e;
            }
            if (lastPosition == null && peekBuffer != null) {
                summary.setLastPosition(peekBuffer.position());
            }
            failure = end(failure);
            if (failure != null) {
                throw failure;
            }

        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new RuntimeException(e);
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    // commits what is queued, writes the report and the summary, and ends the summary, each step even when one before
    // it failed, so that a check that fails ends FAILED and never stays RUNNING; returns the first failure, the later
    // ones added to it as suppressed
    private Exception end(Exception failure) {
        // the thread's interrupt flag is held back while this runs, as an interruptible write would fail at once with
        // it set, and given back after: the check ended by an interrupt still ends its index, report and summary
        boolean interrupted = Thread.interrupted();
        try {
            return ended(failure);
        } finally {
            if (interrupted) {
                Thread.currentThread().interrupt();
            }
        }
    }

    private Exception ended(Exception failure) {
        Exception first = failure;
        try {
            index.commitQueue();
        } catch (RuntimeException e) {
            first = first(first, e);
        }
        try {
            generateReport();
        } catch (RuntimeException e) {
            first = first(first, e);
        }
        if (first != null) {
            summary.setFailed();
        }
        summary.setEnded();
        try {
            generateSummary(summary.build());
        } catch (RuntimeException e) {
            first = first(first, e);
        }
        return first;
    }

    private static Exception first(Exception first, Exception later) {
        if (first == null) {
            return later;
        }
        first.addSuppressed(later);
        return first;
    }

    /**
     * Stops the job.
     */
    public void terminate() {
        terminated.set(true);
    }

    /**
     * Writes the summary.
     *
     * @param summary the summary
     */
    public void generateSummary(IntegrityCheckJobSummary.Summary summary) {
        try {
            Path summaryFilenamePath = index.getDatabaseDir().resolve("report").resolve("summary.json");
            Files.createDirectories(summaryFilenamePath.getParent());
            String jsonSummary = PrettyJson.of(summary);
            Files.write(summaryFilenamePath, jsonSummary.getBytes());
        } catch (IOException e) {
            throw new RuntimeException(e);
        }
    }

    /**
     * Writes the report of the duplicate positions.
     */
    public void generateReport() {
        Path reportPath = index.getDatabaseDir().resolve("report");
        String reportId = TimeOrderedIds.generate().toString() + ".json";
        LOG.info("Generating report to: {}/{}", reportPath, reportId);

        AtomicReference<SequenceKey> prevSequenceKey = new AtomicReference<>();
        Map<String, Set<UUID>> duplicatePositionAndIdSet = new LinkedHashMap<>();
        Map<String, AtomicLong> duplicatePositionCounter = new LinkedHashMap<>();

        try (JsonArrayWriter writer = new JsonArrayWriter(reportPath, reportId, 5000)) {
            index.readSequence((sequenceKey, hasNext) -> {
                // mark first position
                if (prevSequenceKey.get() == null) {
                    prevSequenceKey.set(sequenceKey);
                    return;
                }

                // check if we hit a duplicate on stream
                if (prevSequenceKey.get().position().equals(sequenceKey.position())) {
                    // make counters for position and increment duplicateCount
                    duplicatePositionAndIdSet.computeIfAbsent(prevSequenceKey.get().position(), duplicateIdSet -> new TreeSet<>(TimeOrderedIds.ORDER)).add(prevSequenceKey.get().id());
                    duplicatePositionAndIdSet.get(sequenceKey.position()).add(sequenceKey.id());
                }

                // if we got duplicates then write data
                if (duplicatePositionAndIdSet.size() > 0 && (!prevSequenceKey.get().position().equals(sequenceKey.position()) || !hasNext)) {
                    ObjectNode positionNode = writer.mapper().createObjectNode();
                    ArrayNode idArray = writer.mapper().createArrayNode();
                    Set<UUID> idSet = duplicatePositionAndIdSet.get(prevSequenceKey.get().position());
                    idSet.forEach(id -> {
                        idArray.add(id.toString());
                    });
                    duplicatePositionCounter.computeIfAbsent(prevSequenceKey.get().position(), counter -> new AtomicLong()).set(idSet.size());
                    positionNode.set(prevSequenceKey.get().position(), idArray);
                    writer.write(positionNode);
                    duplicatePositionAndIdSet.clear();
                }

                // move marker to next
                prevSequenceKey.set(sequenceKey);
            });
        }

        summary.setReportPath(reportPath);
        summary.setDuplicateReportId(reportId);
        summary.setDuplicatePositionStats(duplicatePositionCounter);
        LOG.info("Done generating report");
    }

    /**
     * The job's summary.
     *
     * @return the summary
     */
    public IntegrityCheckJobSummary.Summary getSummary() {
        return summary.build();
    }

}
