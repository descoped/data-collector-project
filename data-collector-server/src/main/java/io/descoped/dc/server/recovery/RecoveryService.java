package io.descoped.dc.server.recovery;

import io.descoped.config.DynamicConfiguration;
import io.descoped.dc.api.content.ContentStore;
import io.descoped.dc.core.util.CommonUtils;
import io.descoped.dc.core.util.OwnThread;
import io.descoped.dc.server.ServerStop;
import io.descoped.dc.server.base.spi.Service;
import io.descoped.dc.server.content.ContentStoreComponent;
import io.descoped.dc.server.content.TopicClaims;
import io.descoped.dc.server.db.SequenceDbHelper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;

import static io.descoped.dc.server.db.SequenceDbHelper.getSequenceDatabaseLocation;

/*
 * Run the integrity checker before running recovery.
 */

/**
 * Runs recoveries: copies a topic to another, one message per position, from an integrity check's index.
 */
public class RecoveryService implements Service {

    private static final Logger LOG = LoggerFactory.getLogger(RecoveryService.class);

    private final DynamicConfiguration configuration;
    private final ContentStoreComponent contentStoreComponent;
    private final RecoveryContentStoreComponent recoveryContentStoreComponent;
    final Map<String, CompletableFuture<RecoveryWorker>> jobFutures = new ConcurrentHashMap<>();
    final Map<String, RecoveryWorker> jobs = new ConcurrentHashMap<>();
    // the source topics whose recovery is starting or running, claimed before it starts (#67)
    private final Set<String> active = ConcurrentHashMap.newKeySet();
    // the source topics asked to stop while their recovery was starting: it stops itself when it registers
    private final Set<String> cancelWhenRegistered = ConcurrentHashMap.newKeySet();
    private final TopicClaims topicClaims;
    private final Duration stopTimeout;

    /**
     * Creates the service.
     *
     * @param configuration the configuration
     * @param contentStoreComponent         the content store copied from
     * @param recoveryContentStoreComponent the content store copied to
     */
    public RecoveryService(DynamicConfiguration configuration, ContentStoreComponent contentStoreComponent, RecoveryContentStoreComponent recoveryContentStoreComponent) {
        this.configuration = configuration;
        this.contentStoreComponent = contentStoreComponent;
        this.recoveryContentStoreComponent = recoveryContentStoreComponent;
        this.topicClaims = contentStoreComponent.topicClaims();
        this.stopTimeout = ServerStop.timeout(configuration);
    }

    @Override
    public boolean isEnabled() {
        return true;
    }

    @Override
    public void start() {
        // a recovery starts on request (createRecoveryWorker)
    }

    @Override
    public void stop() {
        // also a recovery that is still starting: it stops when it registers
        for (String topic : active) {
            cancel(topic);
        }
        for (Map.Entry<String, RecoveryWorker> entry : jobs.entrySet()) {
            entry.getValue().terminate();
        }
        // the stores are closed after the services have stopped: the recoveries have ended by then (S7)
        ServerStop.await(jobFutures.values(), stopTimeout);
    }

    List<Path> getSequenceDatabaseList() {
        return SequenceDbHelper.topicDirectories(getSequenceDatabaseLocation(configuration));
    }

    // whether a recovery of the topic is starting or running
    boolean isActive(String fromTopic) {
        return active.contains(fromTopic);
    }

    // false when a recovery of the topic is starting or running, an integrity check or another recovery has one of the
    // two topics, or the target holds messages: a recovery copies to a new topic, so a run again after one that was
    // stopped writes nothing twice
    boolean createRecoveryWorker(String fromTopic, String toTopic) {
        if (fromTopic.equals(toTopic)) {
            throw new IllegalArgumentException("A recovery copies a topic to another topic");
        }
        Path dbLocation = getSequenceDatabaseLocation(configuration);
        LOG.trace("Database path: {}", dbLocation);
        if (!dbLocation.toFile().exists()) {
            throw new IllegalStateException("Lmdb Location does not exist: " + dbLocation.toString());
        }
        if (!active.add(fromTopic)) {
            return false;
        }
        // an integrity check replaces the index this recovery reads, and the target topic has one writer (S6)
        Set<String> topics = Set.copyOf(List.of(fromTopic, toTopic));
        if (!topicClaims.claim(topics)) {
            active.remove(fromTopic);
            return false;
        }
        boolean started = false;
        try {
            ContentStore target = recoveryContentStoreComponent.getDelegate();
            if (target.contentStream().lastMessage(toTopic) != null) {
                return false;
            }
            jobFutures.put(fromTopic, startRecovery(fromTopic, toTopic, topics));
            started = true;
        } finally {
            if (!started) {
                topicClaims.release(topics);
                active.remove(fromTopic);
            }
        }
        return true;
    }

    // asks the topic's recovery to stop, also one that is still starting
    void cancel(String fromTopic) {
        RecoveryWorker worker = jobs.get(fromTopic);
        if (worker != null && worker.monitor().running.get()) {
            worker.terminate();
        } else if (active.contains(fromTopic)) {
            // not registered yet: it stops itself when it registers; checked again in case it registered in between,
            // and terminating twice is harmless
            cancelWhenRegistered.add(fromTopic);
            RecoveryWorker registered = jobs.get(fromTopic);
            if (registered != null && registered != worker) {
                registered.terminate();
            }
        }
    }

    private CompletableFuture<RecoveryWorker> startRecovery(String fromTopic, String toTopic, Set<String> topics) {
        return CompletableFuture.supplyAsync(() -> {
            RecoveryWorker recoveryWorker = new RecoveryWorker(configuration, contentStoreComponent, recoveryContentStoreComponent);
            jobs.put(fromTopic, recoveryWorker);
            if (cancelWhenRegistered.remove(fromTopic)) {
                recoveryWorker.terminate();
            }
            recoveryWorker.recover(fromTopic, toTopic);
            LOG.trace("Completed Recovery!");
            return recoveryWorker;
        }, OwnThread.named("dc-recovery-" + fromTopic)).whenComplete((recoveryWorker, throwable) -> {
            cancelWhenRegistered.remove(fromTopic);
            topicClaims.release(topics);
            active.remove(fromTopic);
        }).exceptionally(throwable -> {
            LOG.error("Ended exceptionally with error: {}", CommonUtils.captureStackTrace(throwable));
            switch (throwable) {
                case RuntimeException runtimeException -> throw runtimeException;
                case Error error -> throw error;
                default -> throw new RuntimeException(throwable);
            }
        });
    }
}
