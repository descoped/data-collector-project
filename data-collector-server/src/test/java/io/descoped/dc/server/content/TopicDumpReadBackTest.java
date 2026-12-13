package io.descoped.dc.server.content;

import io.descoped.config.DynamicConfiguration;
import io.descoped.dc.api.content.ContentStore;
import io.descoped.dc.api.content.ContentStoreProvider;
import io.descoped.dc.api.content.ContentStreamBuffer;
import io.descoped.dc.api.content.ContentStreamConsumer;
import io.descoped.dc.api.model.Specification;
import io.descoped.dc.server.SpecificationTexts;
import io.descoped.dc.server.task.TaskSettings;
import io.descoped.dc.server.task.WorkerService;
import io.descoped.dc.test.server.TestServer;
import io.descoped.dc.testkit.simulator.SimulatedSource;
import io.descoped.dc.testkit.simulator.SourceExchange;
import io.descoped.dc.testkit.simulator.SourceHost;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/*
 * The server's files dump follows one topic while the server's tasks write it and read it back, through the same
 * content store. Each read uses a consumer of its own. Before, the stream gave one consumer of a topic to every
 * caller, so a run's read took the dump's consumer, received from where the dump was and closed it when it ended: the
 * dump stopped with a closed consumer and missed what came after (#314), and with the dump on the page topic a later
 * run that reads its records back waited on the consumer the dump was draining and sent no request (#315).
 *
 * Each test runs the server's own tasks (WorkerService) twice on the filesystem provider, as the compose setups do, the
 * second run reading the dumped topic back, and holds the dump to every message of its topic. The topics are read
 * only after the server has stopped, by a store of the test's own on the same folders, so no consumer of the test's
 * is the server's.
 */
class TopicDumpReadBackTest {

    static final String TOPIC = "orders";

    final Orders orders = new Orders();
    final SourceHost host = SourceHost.start().serve("shop", orders);
    final Path root = Path.of("target", "dump-read-back", UUID.randomUUID().toString()).toAbsolutePath();
    TestServer server;

    @AfterEach
    void stop() {
        try {
            if (server != null) {
                server.stop();
            }
        } finally {
            host.close();
        }
    }

    // #314: a pass the task's limit stopped goes on in a later run, whose first request the source refuses with the
    // restart status: the new pass reads back from the topic what the stopped pass wrote, so as to skip it
    @Test
    @Timeout(180)
    void thatTheDumpOfATopicKeepsEveryMessageWhenARunReadsTheTopicBack() throws Exception {
        Specification specification = SpecificationTexts.read("""
                specification shop "the orders of a shop" {
                  uses api 1, jq 1
                  topic "%s"
                  source "%s" {
                    header accept = "application/json"
                  }

                  feed orders "/shop/orders?page=${page}" {
                    start page = 1
                    items jq '.orders[]' key jq '.id' {
                      store order
                    }
                    next page = jq '.nextPage'
                    restart when status 410
                  }
                }
                """.formatted(TOPIC, origin()));

        WorkerService tasks = start(TOPIC);
        run(tasks, specification, new TaskSettings(2, null, null, Map.of(), null));
        assertTrue(settled(TOPIC) > 0, "the dump follows the first run");

        orders.refuseOnce();
        int requests = orders.requests.get();
        run(tasks, specification, TaskSettings.DEFAULTS);
        assertTrue(orders.requests.get() > requests, "the second run asks the source");

        assertTheDumpKeepsEveryMessage(TOPIC, List.of("o1", "o2", "o3"));
    }

    // #315: a pass from a carried time with an overlap reads back from the page topic what the pass before listed
    @Test
    @Timeout(180)
    void thatALaterRunReadsThePageTopicBackWhileItIsDumped() throws Exception {
        Specification specification = SpecificationTexts.read("""
                specification changes "the orders of a shop changed since the last run" {
                  uses api 1, jq 1
                  topic "%s"
                  parameter since = "2026-11-01T00:00:00Z"
                  source "%s" {
                    header accept = "application/json"
                  }

                  feed orders "/shop/orders?page=${page}&updatedSince=${since}" {
                    start page = 1
                    items jq '.orders[]' key jq '.id' {
                      store order
                    }
                    next page = jq '.nextPage'
                    carry since = started minus 10m as "uuuu-MM-dd'T'HH:mm:ss'Z'" in "UTC"
                  }
                }
                """.formatted(TOPIC, origin()));

        String pages = TOPIC + "-pages";
        WorkerService tasks = start(pages);
        run(tasks, specification, TaskSettings.DEFAULTS);
        assertTrue(settled(pages) > 0, "the dump follows the first run");

        orders.grow();
        int requests = orders.requests.get();
        run(tasks, specification, TaskSettings.DEFAULTS);
        assertTrue(orders.requests.get() > requests, "the second run asks the source");

        assertTheDumpKeepsEveryMessage(pages, List.of("o1", "o2", "o3", "o4"));
    }

    private WorkerService start(String dumped) {
        Map<String, String> configuration = new LinkedHashMap<>(storage(root.resolve("temp")));
        configuration.put("data.collector.dump.enabled", "true");
        configuration.put("data.collector.dump.directory", root.resolve("dump").toString());
        configuration.put("data.collector.dump.topic", dumped);
        configuration.put("data.collector.lmdb.directory", "./target/test-server");
        DynamicConfiguration.Builder builder = DynamicConfiguration.builder();
        configuration.forEach(builder::value);
        server = TestServer.create(builder.build());
        server.start();
        return server.getApplication().unwrap(WorkerService.class);
    }

    // the topics in Avro files of a folder of the test's, as the compose setups keep them
    private Map<String, String> storage(Path temp) {
        Map<String, String> storage = new LinkedHashMap<>();
        storage.put("data.collector.content.store", "rawdata");
        storage.put("rawdata.client.provider", "filesystem");
        storage.put("filesystem.storage-folder", root.resolve("store").toString());
        storage.put("local-temp-folder", temp.toString());
        storage.put("avro-file.max.seconds", "60");
        storage.put("avro-file.max.bytes", "67108864");
        storage.put("avro-file.sync.interval", "200");
        storage.put("listing.min-interval-seconds", "0");
        return storage;
    }

    // the dump's folders, one for each position of the topic, against the topic as a store of the test's reads it once
    // the server has stopped
    private void assertTheDumpKeepsEveryMessage(String dumped, List<String> entries) throws InterruptedException {
        int dumpedInAll = settled(dumped);
        server.stop();
        server = null;
        try (ContentStore reader = ContentStoreProvider.open("rawdata", storage(root.resolve("temp-reader")))) {
            assertEquals(entries, positions(reader, TOPIC), "each entry once");
            List<String> positions = positions(reader, dumped);
            assertEquals(positions.stream().distinct().count(), dumpedInAll, "the dump of " + dumped + " keeps every"
                    + " message, also those written after the run read the topic back: " + positions);
        }
    }

    private String origin() {
        String shop = host.url("shop");
        return shop.substring(0, shop.length() - "/shop".length());
    }

    // the task on the server, to its end
    private static void run(WorkerService tasks, Specification specification, TaskSettings settings)
            throws InterruptedException {
        String id = tasks.createOrRejectTask(specification, settings);
        assertNotNull(id, "the task runs");
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(60);
        while (!tasks.list().isEmpty()) {
            if (System.nanoTime() > deadline) {
                tasks.cancelTask(id);
                throw new AssertionError("the task did not end within 60 seconds");
            }
            Thread.sleep(50);
        }
    }

    // the dump's folders of a topic, once their number has not changed for two seconds (at most 30 seconds)
    private int settled(String dumped) throws InterruptedException {
        Path folder = root.resolve("dump").resolve(dumped);
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(30);
        int count = folders(folder);
        long since = System.nanoTime();
        while (System.nanoTime() < deadline && (count == 0 || System.nanoTime() - since < TimeUnit.SECONDS.toNanos(2))) {
            Thread.sleep(100);
            int now = folders(folder);
            if (now != count) {
                count = now;
                since = System.nanoTime();
            }
        }
        return count;
    }

    private static int folders(Path folder) {
        try (Stream<Path> paths = Files.list(folder)) {
            return (int) paths.filter(Files::isDirectory).count();
        } catch (NoSuchFileException _) {
            return 0;
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    private static List<String> positions(ContentStore store, String topic) throws InterruptedException {
        List<String> positions = new ArrayList<>();
        try (ContentStreamConsumer consumer = store.contentStream().consumer(topic)) {
            for (ContentStreamBuffer message; (message = consumer.receive(1, TimeUnit.SECONDS)) != null; ) {
                positions.add(message.position());
            }
        }
        return positions;
    }

    // a shop of orders on pages of two, which grows by one order or refuses a request once; it takes any other value of
    // the query
    static final class Orders implements SimulatedSource {
        final AtomicInteger requests = new AtomicInteger();
        final AtomicBoolean refuse = new AtomicBoolean();
        volatile int count = 3;

        void grow() {
            count++;
        }

        // the next request is answered 410, as a source answers a link it no longer takes
        void refuseOnce() {
            refuse.set(true);
        }

        @Override
        public void serve(SourceExchange exchange) throws IOException {
            requests.incrementAndGet();
            if (refuse.compareAndSet(true, false)) {
                exchange.answer(410, Map.of(), new byte[0]);
                return;
            }
            String target = exchange.target();
            int from = target.indexOf("page=") + "page=".length();
            int to = target.indexOf('&', from);
            int page = Integer.parseInt(to < 0 ? target.substring(from) : target.substring(from, to));
            int last = Math.min(count, page * 2);
            List<String> items = new ArrayList<>();
            for (int n = (page - 1) * 2 + 1; n <= last; n++) {
                items.add("{\"id\":\"o" + n + "\"}");
            }
            String next = last < count ? String.valueOf(page + 1) : "null";
            byte[] body = ("{\"orders\":[" + String.join(",", items) + "],\"nextPage\":" + next + "}")
                    .getBytes(StandardCharsets.UTF_8);
            exchange.answer(200, Map.of("Content-Type", List.of("application/json")), body);
        }
    }
}
