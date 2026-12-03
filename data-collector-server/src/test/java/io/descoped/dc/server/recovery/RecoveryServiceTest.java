package io.descoped.dc.server.recovery;

import io.descoped.dc.server.db.SequenceDbHelper;
import io.descoped.config.DynamicConfiguration;
import io.descoped.dc.server.content.ContentStoreComponent;
import io.descoped.dc.server.integrity.IntegrityCheckService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;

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
}
