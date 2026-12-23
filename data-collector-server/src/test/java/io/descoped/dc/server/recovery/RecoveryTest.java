package io.descoped.dc.server.recovery;

import io.descoped.config.DynamicConfiguration;
import io.descoped.dc.api.content.ContentStore;
import io.descoped.dc.api.content.ContentStream;
import io.descoped.dc.api.content.ContentStreamBuffer;
import io.descoped.dc.api.content.ContentStreamConsumer;
import io.descoped.dc.api.content.ContentStreamProducer;
import io.descoped.dc.api.ids.TimeOrderedIds;
import io.descoped.dc.core.util.CommonUtils;
import io.descoped.dc.server.content.ContentStoreComponent;
import io.descoped.dc.server.db.LmdbEnvironment;
import io.descoped.dc.server.db.SequenceDbHelper;
import io.descoped.dc.server.integrity.IntegrityCheckIndex;
import io.descoped.dc.server.integrity.IntegrityCheckJob;
import io.descoped.dc.server.integrity.IntegrityCheckJobSummary;
import io.descoped.dc.server.integrity.IntegrityCheckService;
import io.descoped.dc.test.client.ResponseHelper;
import io.descoped.dc.test.client.TestClient;
import io.descoped.dc.test.server.TestServer;
import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.Test;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * Test requires vm arg: --add-opens java.base/java.nio=lmdbjava --add-exports=java.base/sun.nio.ch=lmdbjava
 */
class RecoveryTest {

    static final int NUMBER_OF_MESSAGES = 25000;
    private static final Logger LOG = LoggerFactory.getLogger(RecoveryTest.class);

    static void produceMessages(ContentStream contentStream, String prefixTopic) {
        try (ContentStreamProducer producer = contentStream.producer(prefixTopic + "test-stream")) {
            int min = (int) Math.round(NUMBER_OF_MESSAGES * 0.75);
            int max = NUMBER_OF_MESSAGES - 1;
            for (int n = 0; n < NUMBER_OF_MESSAGES; n++) {
                producer.publishBuilders(producer.builder().position(String.valueOf(n)).put("entry", "DATA".getBytes(StandardCharsets.UTF_8)));

                if (n >= min) {
                    int randomPosition = ThreadLocalRandom.current().nextInt(n, max + 1);
                    producer.publishBuilders(producer.builder().position(String.valueOf(randomPosition)).put("entry", "DATA".getBytes(StandardCharsets.UTF_8)));
                }
            }
            LOG.trace("Produced {} messages", NUMBER_OF_MESSAGES - 1);
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    /*
     * Waits until the integrity check of the topic has ended. A job is registered before it starts, with the status
     * CLOSED, so waiting only while it is RUNNING can return before it has run; on a slow machine the index was then
     * still empty when the recovery read it. The summary says it ended before the job has closed its index and released
     * the topic, and a recovery asked for in between is refused with 409: isJobRunning is false once it is released.
     */
    static void awaitIntegrityCheck(IntegrityCheckService integrityCheckService, String topic) throws InterruptedException {
        String notEnded = Instant.EPOCH.toString();
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(120);
        while (true) {
            IntegrityCheckJobSummary.Summary summary = null;
            try {
                summary = integrityCheckService.getJobSummary(topic);
            } catch (IllegalStateException _) {
                // not registered yet
            }
            if (summary != null && !"RUNNING".equals(summary.status) && !notEnded.equals(summary.ended)
                    && !integrityCheckService.isJobRunning(topic)) {
                return;
            }
            if (System.nanoTime() > deadline) {
                throw new AssertionError("The integrity check of " + topic + " did not end within 120 seconds");
            }
            Thread.sleep(50);
        }
    }

    @Disabled("Developer tool: reads a local integrity check index in certs/lmdb")
    @Test
    void readIndex() {
        DynamicConfiguration configuration = DynamicConfiguration.builder()
                .value("data.collector.content.store", "rawdata")
                .value("rawdata.client.provider", "memory")
                .value("data.collector.integrity-check.timeout", "PT1S")
                .value("data.collector.lmdb.max-bytes", "104857600")
                .build();

        Path dbLocation = CommonUtils.currentPath().resolve("certs").resolve("lmdb");
        LmdbEnvironment lmdbEnvironment = new LmdbEnvironment(configuration, dbLocation, "ske-freg");

        long past = System.currentTimeMillis();
        SequenceDbHelper sequenceDbHelper = new SequenceDbHelper(lmdbEnvironment, lmdbEnvironment.open());
        PositionAndIdVersion firstPosition = sequenceDbHelper.findFirstPosition();
        PositionAndIdVersion lastPosition = sequenceDbHelper.findLastPosition();
        long now = System.currentTimeMillis() - past;
        LOG.trace("Time take: {}", now);
        LOG.trace("First: {} -> {} -> {}",
                firstPosition.position(),
                firstPosition.id(),
                new Date(TimeOrderedIds.timestamp(firstPosition.id()))
        );
        LOG.trace("Last: {} -> {} -> {}",
                lastPosition.position(),
                lastPosition.id(),
                new Date(TimeOrderedIds.timestamp(lastPosition.id()))
        );
    }

    @Disabled("Racy: it re-runs a recovery and cancels it at once with DELETE, expecting 200, but the re-run can end first and the controller then answers 404")
    @Test
    void testController() throws InterruptedException {
        DynamicConfiguration configuration = DynamicConfiguration.builder()
                .value("data.collector.content.store", "rawdata")
                .value("rawdata.client.provider", "memory")
                .value("data.collector.integrity-check.timeout", "PT1S")
                .value("data.collector.lmdb.max-bytes", "104857600")
                .value("data.collector.lmdb.directory", "./target")
                .build();

        TestServer server = TestServer.create(configuration);
        TestClient client = TestClient.create(server);
        server.start();

        ContentStoreComponent contentStoreComponent = server.getApplication().unwrap(ContentStoreComponent.class);
        ContentStore contentStore = contentStoreComponent.getDelegate();

        Thread producerThread = new Thread(() -> produceMessages(contentStore.contentStream(), "source-"));
        producerThread.start();
        producerThread.join();

        IntegrityCheckService integrityCheckService = server.getApplication().unwrap(IntegrityCheckService.class);
        integrityCheckService.createJob("source-test-stream");
        awaitIntegrityCheck(integrityCheckService, "source-test-stream");
        Thread.sleep(1500);
        LOG.trace("Completed integrity check !!");

        {
            ResponseHelper<String> responseHelper = client.put("/recovery/source-test-stream?toTopic=target-test-stream");
            responseHelper.expect201Created();
        }

        {
            ResponseHelper<String> responseHelper = client.get("/recovery");
            responseHelper.expect200Ok();
            LOG.trace("workers: {}", responseHelper.body());
        }

        {
            ResponseHelper<String> responseHelper = client.get("/recovery/source-test-stream");
            responseHelper.expect200Ok();
            LOG.trace("summary: {}", responseHelper.body());
        }

        RecoveryService recoveryService = server.getApplication().unwrap(RecoveryService.class);
        CompletableFuture<RecoveryWorker> future = recoveryService.jobFutures.get("source-test-stream");
        future.join();

        {
            ResponseHelper<String> responseHelper = client.get("/recovery/source-test-stream");
            responseHelper.expect200Ok();
            LOG.trace("summary: {}", responseHelper.body());
        }

        {
            recoveryService.jobFutures.clear();
            recoveryService.jobs.clear();
            ResponseHelper<String> responseHelper = client.put("/recovery/source-test-stream?toTopic=target-test-stream");
            responseHelper.expect201Created();
            client.delete("/recovery/source-test-stream").expect200Ok();
        }

        LOG.trace("Shutdown test");
        Thread.sleep(500);
        server.stop();
    }

    @Test
    void readIndexAndConsumerSourceAndProduceTarget() throws InterruptedException {
        DynamicConfiguration configuration = DynamicConfiguration.builder()
                .value("data.collector.content.store", "rawdata")
                .value("rawdata.client.provider", "memory")
                .value("data.collector.integrity-check.timeout", "PT1S")
                .value("data.collector.lmdb.max-bytes", "104857600")
                .value("data.collector.lmdb.directory", "./target")
                .build();

        TestServer server = TestServer.create(configuration);
        server.start();

        ContentStoreComponent contentStoreComponent = server.getApplication().unwrap(ContentStoreComponent.class);
        ContentStore contentStore = contentStoreComponent.getDelegate();

        RecoveryContentStoreComponent recoveryContentStoreComponent = server.getApplication().unwrap(RecoveryContentStoreComponent.class);
        ContentStore recoveryContentStore = recoveryContentStoreComponent.getDelegate();

        /*
         * Produce random source data
         * Generate sequenceDb index
         * Find First and Last Position
         * Consume source and Produce target
         */

        Thread producerThread = new Thread(() -> produceMessages(contentStore.contentStream(), "source-"));
        producerThread.start();
        producerThread.join();

        IntegrityCheckService integrityCheckService = server.getApplication().unwrap(IntegrityCheckService.class);
        integrityCheckService.createJob("source-test-stream");
        awaitIntegrityCheck(integrityCheckService, "source-test-stream");
        Thread.sleep(1500);
        LOG.trace("Completed integrity check !!");

        RecoveryWorker recoveryWorker = new RecoveryWorker(configuration, contentStoreComponent, recoveryContentStoreComponent);
        recoveryWorker.recover("source-test-stream", "target-test-stream");

        try (ContentStreamConsumer consumer = recoveryContentStore.contentStream().consumer("target-test-stream")) {
            ContentStreamBuffer buffer;
            ContentStreamBuffer peekBuffer = null;
            while ((buffer = consumer.receive(1, TimeUnit.SECONDS)) != null) {
                peekBuffer = buffer;
                if (Integer.parseInt(buffer.position()) < 10) {
                    LOG.trace("{} [{}]: {} ({} buffers)", buffer.position(), buffer.id(), new Date(TimeOrderedIds.timestamp(buffer.id())), buffer.data().size());
                }
            }
            assertNotNull(peekBuffer, "nothing was recovered to the target topic");
            LOG.trace("{} [{}]: {} ({} buffers)", peekBuffer.position(), peekBuffer.id(), new Date(TimeOrderedIds.timestamp(peekBuffer.id())), peekBuffer.data().size());
        } catch (Exception e) {
            throw new RuntimeException(e);
        }

        Thread.sleep(1000);

        server.stop();
    }

    // #60: an index without a duplicate position has no stop message; recovery refuses before it copies anything
    @Test
    void thatRecoveryWithoutDuplicatesFailsBeforeCopying() throws Exception {
        DynamicConfiguration configuration = DynamicConfiguration.builder()
                .value("data.collector.content.store", "rawdata")
                .value("rawdata.client.provider", "memory")
                .value("data.collector.integrity-check.timeout", "PT1S")
                .value("data.collector.lmdb.max-bytes", "104857600")
                .value("data.collector.lmdb.directory", "./target")
                .build();
        ContentStoreComponent contentStoreComponent = ContentStoreComponent.create(configuration);
        RecoveryContentStoreComponent recoveryContentStoreComponent = RecoveryContentStoreComponent.create(configuration);
        try {
            ContentStore contentStore = contentStoreComponent.getDelegate();
            try (ContentStreamProducer producer = contentStore.contentStream().producer("unique-test-stream")) {
                for (String position : new String[]{"a", "b", "c"}) {
                    producer.publishBuilders(producer.builder().position(position).put("entry", "DATA".getBytes(StandardCharsets.UTF_8)));
                }
            }
            Path dbLocation = SequenceDbHelper.getSequenceDatabaseLocation(configuration);
            LmdbEnvironment.removePath(SequenceDbHelper.topicDirectory(dbLocation, "unique-test-stream"));
            try (LmdbEnvironment lmdbEnvironment = new LmdbEnvironment(configuration, dbLocation, "unique-test-stream");
                 IntegrityCheckIndex index = new IntegrityCheckIndex(lmdbEnvironment)) {
                new IntegrityCheckJob(configuration, contentStoreComponent, index, new IntegrityCheckJobSummary()).consume("unique-test-stream");
            }

            RecoveryWorker recoveryWorker = new RecoveryWorker(configuration, contentStoreComponent, recoveryContentStoreComponent);
            assertThrows(IllegalStateException.class, () -> recoveryWorker.recover("unique-test-stream", "unique-target-stream"));
            assertEquals("FAILED", recoveryWorker.monitor().build().status, "a recovery that fails says so (S6)");
            ContentStore recoveryContentStore = recoveryContentStoreComponent.getDelegate();
            try (ContentStreamConsumer consumer = recoveryContentStore.contentStream().consumer("unique-target-stream")) {
                assertNull(consumer.receive(1, TimeUnit.SECONDS), "nothing is copied to the target topic");
            }
        } finally {
            recoveryContentStoreComponent.close();
            contentStoreComponent.close();
        }
    }

    // the duplicate position that sorts last in the index (by its length, then its bytes) counts too: recovery stops
    // after the oldest message of every position the topic holds again later, so the target holds each position once
    @Test
    void thatRecoveryStopsAtTheDuplicateThatSortsLast() throws Exception {
        assertEquals(List.of("100"), recovered("last-a", "100", "100", "2", "2"));
        assertEquals(List.of("1", "2", "10"), recovered("last-b", "1", "2", "10", "10"));
    }

    // the index is in the order of its keys, a hash of each position, not the order of the positions: the stop message
    // is the oldest message of every duplicate group, whatever the groups' order, so the target holds what came before
    // the topic first repeated a position (here only "a0"). The hashes of these positions put a2's group before a0's
    @Test
    void thatRecoveryStopsAtTheOldestDuplicateWhateverTheOrderOfTheIndex() throws Exception {
        assertEquals(List.of("a0"), recovered("hash-order", "a0", "a1", "a2", "a3", "a4", "a5",
                "a0", "a1", "a2", "a3", "a4", "a5"));
    }

    // recovery copies only to a new topic: a target that is its source is refused (400), and so is one that holds
    // messages (409), such as the target of a recovery that ran before, which would then hold its positions twice
    @Test
    void thatRecoveryRefusesATargetThatHoldsMessagesOrIsItsSource() throws Exception {
        DynamicConfiguration configuration = DynamicConfiguration.builder()
                .value("data.collector.content.store", "rawdata")
                .value("rawdata.client.provider", "memory")
                .value("data.collector.integrity-check.timeout", "PT1S")
                .value("data.collector.lmdb.max-bytes", "104857600")
                .value("data.collector.lmdb.directory", "./target")
                .build();
        TestServer server = TestServer.create(configuration);
        TestClient client = TestClient.create(server);
        server.start();
        try {
            ContentStore contentStore = server.getApplication().unwrap(ContentStoreComponent.class).getDelegate();
            try (ContentStreamProducer producer = contentStore.contentStream().producer("again-source")) {
                for (String position : new String[]{"1", "2", "2"}) {
                    producer.publishBuilders(producer.builder().position(position).put("entry", "DATA".getBytes(StandardCharsets.UTF_8)));
                }
            }
            IntegrityCheckService integrityCheckService = server.getApplication().unwrap(IntegrityCheckService.class);
            integrityCheckService.createJob("again-source");
            awaitIntegrityCheck(integrityCheckService, "again-source");

            client.put("/recovery/again-source?toTopic=again-source").expect400BadRequest();
            client.put("/recovery/again-source?toTopic=again-target").expect201Created();
            server.getApplication().unwrap(RecoveryService.class).jobFutures.get("again-source").join();
            client.put("/recovery/again-source?toTopic=again-target").expectAnyOf(409);

            ContentStore recoveryContentStore = server.getApplication().unwrap(RecoveryContentStoreComponent.class).getDelegate();
            List<String> recovered = new ArrayList<>();
            try (ContentStreamConsumer consumer = recoveryContentStore.contentStream().consumer("again-target")) {
                ContentStreamBuffer buffer;
                while ((buffer = consumer.receive(1, TimeUnit.SECONDS)) != null) {
                    recovered.add(buffer.position());
                }
            }
            assertEquals(List.of("1", "2"), recovered, "each position once");
        } finally {
            server.stop();
        }
    }

    // a topic of the positions given, checked and recovered to a target topic: the target's positions
    static List<String> recovered(String name, String... positions) throws Exception {
        DynamicConfiguration configuration = DynamicConfiguration.builder()
                .value("data.collector.content.store", "rawdata")
                .value("rawdata.client.provider", "memory")
                .value("data.collector.integrity-check.timeout", "PT1S")
                .value("data.collector.lmdb.max-bytes", "104857600")
                .value("data.collector.lmdb.directory", "./target")
                .build();
        String source = name + "-source";
        String target = name + "-target";
        ContentStoreComponent contentStoreComponent = ContentStoreComponent.create(configuration);
        RecoveryContentStoreComponent recoveryContentStoreComponent = RecoveryContentStoreComponent.create(configuration);
        try {
            ContentStore contentStore = contentStoreComponent.getDelegate();
            try (ContentStreamProducer producer = contentStore.contentStream().producer(source)) {
                for (String position : positions) {
                    producer.publishBuilders(producer.builder().position(position).put("entry", "DATA".getBytes(StandardCharsets.UTF_8)));
                }
            }
            Path dbLocation = SequenceDbHelper.getSequenceDatabaseLocation(configuration);
            LmdbEnvironment.removePath(SequenceDbHelper.topicDirectory(dbLocation, source));
            try (LmdbEnvironment lmdbEnvironment = new LmdbEnvironment(configuration, dbLocation, source);
                 IntegrityCheckIndex index = new IntegrityCheckIndex(lmdbEnvironment)) {
                new IntegrityCheckJob(configuration, contentStoreComponent, index, new IntegrityCheckJobSummary()).consume(source);
            }
            new RecoveryWorker(configuration, contentStoreComponent, recoveryContentStoreComponent).recover(source, target);
            List<String> recovered = new ArrayList<>();
            ContentStore recoveryContentStore = recoveryContentStoreComponent.getDelegate();
            try (ContentStreamConsumer consumer = recoveryContentStore.contentStream().consumer(target)) {
                ContentStreamBuffer buffer;
                while ((buffer = consumer.receive(1, TimeUnit.SECONDS)) != null) {
                    recovered.add(buffer.position());
                }
            }
            return recovered;
        } finally {
            recoveryContentStoreComponent.close();
            contentStoreComponent.close();
        }
    }

    @Test
    void thatLeastVersionIsSelected() {
        UUID v1 = TimeOrderedIds.generate();
        UUID v2 = TimeOrderedIds.generate();
        UUID v3 = TimeOrderedIds.generate();

        PositionAndIdVersion version = new PositionAndIdVersion();

        version.compareAndSet(v2, "1");
        assertEquals(v2, version.id());

        version.compareAndSet(v3, "1");
        assertEquals(v2, version.id());

        version.compareAndSet(v1, "1");
        assertEquals(v1, version.id());

        version.compareAndSet(v3, "1");
        assertEquals(v1, version.id());
    }


}
