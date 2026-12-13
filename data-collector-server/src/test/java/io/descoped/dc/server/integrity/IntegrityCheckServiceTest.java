package io.descoped.dc.server.integrity;

import io.descoped.dc.server.db.LmdbEnvironment;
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
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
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
                .value("data.collector.integrity-check.timeout", "PT3S")
                .value("data.collector.lmdb.max-bytes", "10485760")
                .value("data.collector.lmdb.directory", "./target/integrity-check-service-test")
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
                .value("data.collector.lmdb.directory", directory.resolve("none").toString())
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
                .value("data.collector.integrity-check.timeout", "PT1S")
                .value("data.collector.lmdb.max-bytes", "10485760")
                .value("data.collector.lmdb.directory", "./target/integrity-check-restart-test")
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

    private static boolean awaitEnd(IntegrityCheckService service, String topic) {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(30);
        while (service.isJobRunning(topic) && System.nanoTime() < deadline) {
            LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(50));
        }
        return !service.isJobRunning(topic);
    }

    // server-stores-2: LMDB's map filled up, which left the check RUNNING for ever (the topic could not be checked
    // again before a restart); it ends FAILED, and the topic can be checked again
    @Test
    void thatACheckThatFailsEndsFailedAndTheTopicCanBeCheckedAgain() throws Exception {
        DynamicConfiguration configuration = DynamicConfiguration.builder()
                .value("data.collector.content.store", "rawdata")
                .value("rawdata.client.provider", "memory")
                .value("data.collector.integrity-check.timeout", "PT1S")
                // the least a database takes: 20,000 positions of 36 characters do not fit
                .value("data.collector.lmdb.max-bytes", "1048576")
                .value("data.collector.lmdb.directory", "./target/integrity-check-full-map-test")
                .build();
        ContentStoreComponent contentStoreComponent = ContentStoreComponent.create(configuration);
        IntegrityCheckService service = new IntegrityCheckService(configuration, contentStoreComponent);
        try {
            ContentStore contentStore = contentStoreComponent.getDelegate();
            try (ContentStreamProducer producer = contentStore.contentStream().producer("full-map-topic")) {
                for (int n = 0; n < 20_000; n++) {
                    producer.publishBuilders(producer.builder().position(UUID.randomUUID().toString())
                            .put("entry", "DATA".getBytes(StandardCharsets.UTF_8)));
                }
            }
            assertTrue(service.createJob("full-map-topic"));
            assertTrue(awaitEnd(service, "full-map-topic"), "the failed check no longer runs");

            assertEquals("FAILED", service.getJobSummary("full-map-topic").status);
            assertTrue(service.createJob("full-map-topic"), "the topic is checked again");
            awaitEnd(service, "full-map-topic");
        } finally {
            service.stop();
            contentStoreComponent.close();
        }
    }

    // a check that an interrupt stops still ends its summary (it ends FAILED, never RUNNING) and leaves the thread
    // interrupted for whoever stopped it
    @Test
    void thatAnInterruptedCheckEndsItsSummaryAndKeepsTheInterrupt(@TempDir Path folder) throws Exception {
        DynamicConfiguration configuration = DynamicConfiguration.builder()
                .value("data.collector.content.store", "rawdata")
                .value("rawdata.client.provider", "memory")
                // an empty topic: the check waits this long for a first message, until it is interrupted
                .value("data.collector.integrity-check.timeout", "PT30S")
                .value("data.collector.lmdb.max-bytes", "10485760")
                .build();
        ContentStoreComponent contentStoreComponent = ContentStoreComponent.create(configuration);
        try (LmdbEnvironment lmdb = new LmdbEnvironment(configuration, folder, "interrupted-topic");
             IntegrityCheckIndex index = new IntegrityCheckIndex(lmdb)) {
            IntegrityCheckJobSummary summary = new IntegrityCheckJobSummary();
            IntegrityCheckJob job = new IntegrityCheckJob(configuration, contentStoreComponent, index, summary);
            AtomicReference<Throwable> thrown = new AtomicReference<>();
            AtomicBoolean interrupted = new AtomicBoolean();
            Thread thread = Thread.ofPlatform().start(() -> {
                try {
                    job.consume("interrupted-topic");
                } catch (RuntimeException e) {
                    thrown.set(e);
                }
                interrupted.set(Thread.currentThread().isInterrupted());
            });
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(20);
            while (summary.build().status.equals("CLOSED") && System.nanoTime() < deadline) {
                LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(20));
            }
            // the check has started and waits for a message
            thread.interrupt();
            thread.join(TimeUnit.SECONDS.toMillis(20));

            assertFalse(thread.isAlive(), "the interrupted check ends");
            assertTrue(thrown.get().getCause() instanceof InterruptedException, "the interrupt ends the check");
            assertTrue(interrupted.get(), "the thread is left interrupted");
            assertEquals("FAILED", summary.build().status);
        } finally {
            contentStoreComponent.close();
        }
    }

    // dup-1: a store takes a position of up to 2000 bytes, and the index held 493; a topic with a longer one could not
    // be checked
    @Test
    void thatATopicWithALongPositionIsCheckedWhole() throws Exception {
        DynamicConfiguration configuration = DynamicConfiguration.builder()
                .value("data.collector.content.store", "rawdata")
                .value("rawdata.client.provider", "memory")
                .value("data.collector.integrity-check.timeout", "PT1S")
                .value("data.collector.lmdb.max-bytes", "10485760")
                .value("data.collector.lmdb.directory", "./target/integrity-check-long-position-test")
                .build();
        ContentStoreComponent contentStoreComponent = ContentStoreComponent.create(configuration);
        IntegrityCheckService service = new IntegrityCheckService(configuration, contentStoreComponent);
        try {
            ContentStore contentStore = contentStoreComponent.getDelegate();
            String longPosition = "p".repeat(600);
            try (ContentStreamProducer producer = contentStore.contentStream().producer("long-position-topic")) {
                for (String position : new String[]{longPosition, "short", longPosition, "\u00e5".repeat(900)}) {
                    producer.publishBuilders(producer.builder().position(position).put("entry", "DATA".getBytes(StandardCharsets.UTF_8)));
                }
            }
            assertTrue(service.createJob("long-position-topic"));
            assertTrue(awaitEnd(service, "long-position-topic"));

            IntegrityCheckJobSummary.Summary summary = service.getJobSummary("long-position-topic");
            assertEquals("CLOSED", summary.status);
            assertEquals(4, summary.checkedPositions);
            assertEquals(1, summary.affectedPositions);
            assertEquals(2, summary.duplicatePositions);
            assertTrue(Files.readString(summary.reportPath.resolve(summary.reportId)).contains(longPosition),
                    "the report names the long position");
        } finally {
            service.stop();
            contentStoreComponent.close();
        }
    }
}
