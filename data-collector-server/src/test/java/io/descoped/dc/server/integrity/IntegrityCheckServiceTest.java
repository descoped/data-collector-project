package io.descoped.dc.server.integrity;

import io.descoped.dc.server.db.SequenceDbHelper;
import io.descoped.dc.api.content.ContentStore;
import java.nio.file.Path;
import java.nio.file.Files;
import java.nio.charset.StandardCharsets;
import io.descoped.dc.api.content.ContentStreamProducer;
import io.descoped.config.DynamicConfiguration;
import io.descoped.dc.server.content.ContentStoreComponent;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.LockSupport;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class IntegrityCheckServiceTest {

    // requests for one topic that race: exactly one starts a job, and the topic is free again when it ends (#67)
    @Test
    void thatOnlyOneJobStartsForATopic() throws Exception {
        DynamicConfiguration configuration = DynamicConfiguration.builder()
                .value("data.collector.content.store", "rawdata")
                .value("rawdata.client.provider", "memory")
                // an empty topic: the job waits this long for a first message, then ends
                .value("data.collector.integrityCheck.consumer.timeoutInSeconds", "3")
                .value("data.collector.integrityCheck.dbSizeInMb", "10")
                .value("data.collector.integrityCheck.database.location", "./target/integrity-check-service-test")
                .build();
        ContentStoreComponent contentStoreComponent = ContentStoreComponent.create(configuration);
        try {
            IntegrityCheckService service = new IntegrityCheckService(configuration, contentStoreComponent);
            int requests = 8;
            CountDownLatch start = new CountDownLatch(1);
            List<CompletableFuture<Boolean>> started = new ArrayList<>();
            try (ExecutorService executor = Executors.newFixedThreadPool(requests)) {
                for (int i = 0; i < requests; i++) {
                    started.add(CompletableFuture.supplyAsync(() -> {
                        try {
                            start.await();
                        } catch (InterruptedException e) {
                            Thread.currentThread().interrupt();
                            throw new IllegalStateException(e);
                        }
                        return service.createJob("empty-topic");
                    }, executor));
                }
                start.countDown();
            }
            assertEquals(1, started.stream().filter(CompletableFuture::join).count());
            assertTrue(service.isJobRunning("empty-topic"));

            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(20);
            while (service.isJobRunning("empty-topic") && System.nanoTime() < deadline) {
                LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(50));
            }
            assertFalse(service.isJobRunning("empty-topic"));
            assertTrue(service.createJob("empty-topic"));
            service.stop();
            // S7: the store is closed after the services have stopped, so stop waits for the job it stops
            assertFalse(service.isJobRunning("empty-topic"), "stop returns when the job has ended");
        } finally {
            contentStoreComponent.close();
        }
    }

    // with a store of host state elsewhere (postgres), nothing makes the directory of the indexes before the first
    // check: GET /check-integrity then answered 500, and GET /recovery 400
    @Test
    void thatThereIsNoJobBeforeTheDirectoryOfTheIndexesExists(@TempDir Path directory) throws Exception {
        DynamicConfiguration configuration = DynamicConfiguration.builder()
                .value("data.collector.content.store", "rawdata")
                .value("rawdata.client.provider", "memory")
                .value("data.collector.integrityCheck.database.location", directory.resolve("none").toString())
                .build();
        ContentStoreComponent contentStoreComponent = ContentStoreComponent.create(configuration);
        try {
            IntegrityCheckService service = new IntegrityCheckService(configuration, contentStoreComponent);
            assertEquals(List.of(), service.getJobs());
            assertFalse(service.hasJob("never-checked"));
            assertEquals(List.of(), SequenceDbHelper.topicDirectories(directory.resolve("none")));
        } finally {
            contentStoreComponent.close();
        }
    }

    // S4: a check that an earlier server completed is read from its files, the summary and the full one with the
    // duplicates; before, the summary could not be read back, and the request answered 500
    @Test
    void thatACompletedCheckIsReadByAServiceStartedLater() throws Exception {
        DynamicConfiguration configuration = DynamicConfiguration.builder()
                .value("data.collector.content.store", "rawdata")
                .value("rawdata.client.provider", "memory")
                .value("data.collector.integrityCheck.consumer.timeoutInSeconds", "1")
                .value("data.collector.integrityCheck.dbSizeInMb", "10")
                .value("data.collector.integrityCheck.database.location", "./target/integrity-check-restart-test")
                .build();
        ContentStoreComponent contentStoreComponent = ContentStoreComponent.create(configuration);
        try {
            ContentStore contentStore = contentStoreComponent.getDelegate();
            try (ContentStreamProducer producer = contentStore.contentStream().producer("checked-topic")) {
                for (String position : new String[]{"a", "b", "a"}) {
                    producer.publishBuilders(producer.builder().position(position).put("entry", "DATA".getBytes(StandardCharsets.UTF_8)));
                }
            }
            IntegrityCheckService first = new IntegrityCheckService(configuration, contentStoreComponent);
            assertTrue(first.createJob("checked-topic"));
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(20);
            while (first.isJobRunning("checked-topic") && System.nanoTime() < deadline) {
                LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(50));
            }
            assertFalse(first.isJobRunning("checked-topic"));
            first.stop();

            // a recovery into the topic leaves its tail report beside the check's files
            Path reportPath = SequenceDbHelper.topicDirectory(SequenceDbHelper.getSequenceDatabaseLocation(configuration), "checked-topic").resolve("report");
            Files.writeString(reportPath.resolve("tail-report.json"), "[]");

            IntegrityCheckService later = new IntegrityCheckService(configuration, contentStoreComponent);
            assertTrue(later.hasJob("checked-topic"));
            IntegrityCheckJobSummary.Summary summary = later.getJobSummary("checked-topic");

            assertEquals("checked-topic", summary.topic);
            assertEquals("CLOSED", summary.status);
            assertEquals(3, summary.checkedPositions);
            assertEquals(1, summary.affectedPositions);
            Path full = later.writeJobSummaryReport(summary.reportPath.resolve("checked-topic.json"), summary);
            assertTrue(Files.readString(full).contains("\"a\""), "the duplicates are read from the report beside the summary");
            later.stop();
        } finally {
            contentStoreComponent.close();
        }
    }
}
