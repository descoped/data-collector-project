package io.descoped.dc.server.recovery;

import io.descoped.dc.server.db.SequenceDbHelper;
import io.descoped.config.DynamicConfiguration;
import io.descoped.dc.server.content.ContentStoreComponent;
import io.descoped.dc.server.integrity.IntegrityCheckService;
import io.descoped.dc.test.server.BusyCommonPool;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RecoveryServiceTest {

    // S6: an integrity check replaces the index of its topic and a recovery reads that index and writes another
    // topic, so the two exclude each other on a topic; before, both ran
    @Test
    @Timeout(60)
    void thatAnIntegrityCheckAndARecoveryExcludeEachOtherOnATopic() throws Exception {
        Path location = Path.of("target", "recovery-service-test");
        DynamicConfiguration configuration = DynamicConfiguration.builder()
                .value("content.stream.connector", "rawdata")
                .value("rawdata.client.provider", "memory")
                // an empty topic: the check waits this long for a first message, then ends
                .value("data.collector.integrityCheck.consumer.timeoutInSeconds", "3")
                .value("data.collector.integrityCheck.dbSizeInMb", "10")
                .value("data.collector.integrityCheck.database.location", "./" + location)
                .build();
        // a recovery is refused before anything else when the location of the indexes does not exist
        Files.createDirectories(SequenceDbHelper.getSequenceDatabaseLocation(configuration));
        ContentStoreComponent store = ContentStoreComponent.create(configuration);
        RecoveryContentStoreComponent recoveryStore = RecoveryContentStoreComponent.create(configuration);
        try {
            IntegrityCheckService integrity = new IntegrityCheckService(configuration, store);
            RecoveryService recovery = new RecoveryService(configuration, store, recoveryStore);

            assertTrue(integrity.createJob("checked"));
            assertFalse(recovery.createRecoveryWorker("checked", "copy"), "the check replaces the index the recovery would read");
            assertFalse(recovery.createRecoveryWorker("other", "checked"), "and reads the topic the recovery would write");
            assertFalse(recovery.isActive("checked"));
            assertFalse(recovery.isActive("other"));
            integrity.stop();
            assertFalse(integrity.isJobRunning("checked"));

            // a recovery has its source and its target
            assertTrue(store.topicClaims().claim(Set.of("source", "target")));
            assertFalse(integrity.createJob("source"), "the recovery reads the index the check would replace");
            assertFalse(integrity.createJob("target"));
            assertFalse(recovery.createRecoveryWorker("third", "target"), "a target topic has one recovery");
            store.topicClaims().release(Set.of("source", "target"));

            assertTrue(integrity.createJob("target"), "the topics are free when the recovery has ended");
            integrity.stop();
            recovery.stop();
        } finally {
            recoveryStore.close();
            store.close();
        }
    }

    // An integrity check and a recovery each run on a thread of their own. They once ran in the JVM's common pool,
    // which has one thread on a machine with one or two processors: behind a task or the export of a topic, which held
    // that thread, a check and a recovery were accepted and never started. Here the pool is held by other work, on any
    // machine, and both still run and end (the topic is empty: the check waits 1 s for a first message, and the
    // recovery has no index to read)
    @Test
    @Timeout(60)
    void thatACheckAndARecoveryDoNotNeedTheCommonPool() throws Exception {
        Path location = Path.of("target", "recovery-service-own-threads-test");
        DynamicConfiguration configuration = DynamicConfiguration.builder()
                .value("content.stream.connector", "rawdata")
                .value("rawdata.client.provider", "memory")
                .value("data.collector.integrityCheck.consumer.timeoutInSeconds", "1")
                .value("data.collector.integrityCheck.dbSizeInMb", "10")
                .value("data.collector.integrityCheck.database.location", "./" + location)
                .build();
        Files.createDirectories(SequenceDbHelper.getSequenceDatabaseLocation(configuration));
        ContentStoreComponent store = ContentStoreComponent.create(configuration);
        RecoveryContentStoreComponent recoveryStore = RecoveryContentStoreComponent.create(configuration);
        IntegrityCheckService integrity = new IntegrityCheckService(configuration, store);
        RecoveryService recovery = new RecoveryService(configuration, store, recoveryStore);
        try {
            // the pool is let go before the services are stopped: a stop waits for a job, also for one that is
            // queued on the pool
            try (BusyCommonPool _ = BusyCommonPool.hold()) {
                assertTrue(integrity.createJob("checked"));
                await(() -> !integrity.isJobRunning("checked"), "the check has run and ended");

                assertTrue(recovery.createRecoveryWorker("source", "target"));
                await(() -> !recovery.isActive("source"), "the recovery has run and ended");
            }
        } finally {
            integrity.stop();
            recovery.stop();
            recoveryStore.close();
            store.close();
        }
    }

    private static void await(BooleanSupplier condition, String what) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(30);
        while (!condition.getAsBoolean()) {
            assertTrue(System.nanoTime() < deadline, "not within 30 s: " + what);
            Thread.sleep(50);
        }
    }
}
