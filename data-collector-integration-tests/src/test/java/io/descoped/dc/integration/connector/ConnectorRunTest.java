package io.descoped.dc.integration.connector;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.descoped.dc.api.connector.Answer;
import io.descoped.dc.api.connector.Ask;
import io.descoped.dc.api.connector.Download;
import io.descoped.dc.api.connector.PartChanges;
import io.descoped.dc.api.connector.StreamSlot;
import io.descoped.dc.api.connector.Walk;
import io.descoped.dc.api.connector.WalkFailedException;
import io.descoped.dc.api.connector.WalkTasks;
import io.descoped.dc.api.content.ContentStore;
import io.descoped.dc.api.fetch.FetchInfo;
import io.descoped.dc.api.model.Template;
import io.descoped.dc.testkit.RunStatus;
import io.descoped.dc.test.connector.CatalogSource;
import io.descoped.dc.testkit.SpecificationCase;
import io.descoped.dc.test.connector.ProbeConnector;
import io.descoped.dc.testkit.content.RefusingContentStore;
import io.descoped.dc.testkit.log.CapturedLog;
import io.descoped.dc.testkit.simulator.ScriptedSource;
import io.descoped.dc.testkit.Ending;
import io.descoped.dc.testkit.Message;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A connector's run, on the test connector {@code catalog 1} over the catalog of {@link CatalogSource}: what it writes
 * to the stream and its page topic, how a run goes on after a stop and after its source started a part over, the
 * checkpoints of its state; and, with the probe ({@link ProbeConnector}), what dc refuses of a walk. Both connectors
 * are registered in this module's test resources, as a deployment registers its own, so the runs go through the test
 * kit as an author's would.
 */
class ConnectorRunTest {

    static final String TOPIC = "catalog";

    static final String TEXT = """
            specification CATALOG "Collect a catalog" {
              uses api 1, catalog 1
              topic "catalog"
              source "https://source.test"

              catalog books {
                shelves all {
                  pages
                }
                files up to 1 MB
              }
            }
            """;

    private static final String PROBE = """
            specification PROBE "Probe a walk" {
              uses api 1, probe 1
              topic "probe"
              source "https://source.test"

              probe walk {
                note "first"
              }
            }
            """;

    private static final ObjectMapper JSON = new ObjectMapper();

    private static CatalogSource catalog() {
        CatalogSource catalog = new CatalogSource().pageSize(2).shelf("history", "History").shelf("fiction", "Fiction");
        catalog.book("fiction", "dune", 3).book("fiction", "emma", 4).book("fiction", "ulysses", 5);
        catalog.book("history", "spqr", 6);
        return catalog;
    }

    // the kinds of the records of the page topic, in order
    private static List<String> kinds(SpecificationCase engineCase) throws InterruptedException {
        List<String> kinds = new ArrayList<>();
        for (Message message : engineCase.messages(TOPIC + "-pages")) {
            kinds.add(json(message.position().getBytes(StandardCharsets.UTF_8)).path("kind").asText());
        }
        return kinds;
    }

    private static JsonNode json(byte[] bytes) {
        try {
            return JSON.readTree(bytes);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    @Test
    void aWalkWritesEachShelfAndItsBooksInOrder() throws InterruptedException {
        CatalogSource catalog = catalog();
        try (ConnectorCase engineCase = ConnectorCase.of()) {
            engineCase.source().script(catalog::answer);
            engineCase.run(TEXT).assertCompleted();
            List<String> positions = engineCase.positions(TOPIC);
            assertEquals(List.of("book:fiction/dune:1", "book:fiction/emma:1", "book:fiction/ulysses:1"),
                    positions.subList(1, 4));
            assertTrue(positions.getFirst().startsWith("shelf:fiction:"), positions.toString());
            assertTrue(positions.get(4).startsWith("shelf:history:"), positions.toString());
            assertEquals("book:history/spqr:1", positions.get(5));
            assertEquals(6, positions.size());

            Message dune = engineCase.messages(TOPIC).get(1);
            assertEquals(List.of("book", "content", "manifest.json", "pages"),
                    dune.contents().keySet().stream().sorted().toList());
            assertEquals(CatalogSource.content(1, 3), new String(dune.contents().get("content"),
                    StandardCharsets.US_ASCII));
            assertEquals(1, json(dune.contents().get("book")).path("version").asInt());

            // a pass, a walk record for each page, a checkpoint and the end
            assertEquals(List.of("pass", "walk", "walk", "walk", "checkpoint", "end"), kinds(engineCase));
        }
    }

    @Test
    void aSecondPassWritesOnlyWhatChanged() throws InterruptedException {
        CatalogSource catalog = catalog();
        try (ConnectorCase engineCase = ConnectorCase.of()) {
            engineCase.source().script(catalog::answer);
            engineCase.run(TEXT).assertCompleted();
            int first = engineCase.positions(TOPIC).size();

            catalog.book("fiction", "emma", 7).delete("fiction", "dune").shelf("history", "Ancient history")
                    .shelf("poetry", "Poetry").book("poetry", "odyssey", 2);
            engineCase.run(TEXT).assertCompleted();
            List<String> second = engineCase.positions(TOPIC).subList(first, engineCase.positions(TOPIC).size());
            assertEquals("book:fiction/emma:2", second.get(0));
            assertEquals("book:fiction/dune:deleted:2", second.get(1));
            assertTrue(second.get(2).startsWith("shelf:history:"), second.toString());
            assertTrue(second.get(3).startsWith("shelf:poetry:"), second.toString());
            assertEquals("book:poetry/odyssey:1", second.get(4));
            assertEquals(5, second.size());

            // a pass with nothing new writes nothing; a shelf the catalog no longer lists is gone
            engineCase.run(TEXT).assertCompleted();
            assertEquals(first + 5, engineCase.positions(TOPIC).size());
            catalog.removeShelf("history");
            engineCase.run(TEXT).assertCompleted();
            assertEquals("shelf:history:gone:4", engineCase.positions(TOPIC).getLast());
        }
    }

    @Test
    void aStoppedRunGoesOnAndWritesEachPositionOnce() throws InterruptedException {
        List<String> whole;
        try (ConnectorCase engineCase = ConnectorCase.of()) {
            engineCase.source().script(catalog()::answer);
            engineCase.run(TEXT).assertCompleted();
            whole = engineCase.positions(TOPIC);
        }
        for (int threads = 1; threads <= 4; threads += 3) {
            for (String position : whole) {
                try (ConnectorCase engineCase = ConnectorCase.of()) {
                    engineCase.configure("data.collector.worker.threads", String.valueOf(threads));
                    engineCase.source().script(catalog()::answer);
                    Ending refused = engineCase.run(TEXT, RefusingContentStore.refusingFrom(engineCase.store(),
                            TOPIC, position));
                    assertEquals(RunStatus.FAILED, refused.status(), position);
                    assertEquals(whole.subList(0, whole.indexOf(position)), engineCase.positions(TOPIC), position);
                    engineCase.run(TEXT).assertCompleted();
                    assertEquals(whole, engineCase.positions(TOPIC), "stopped at " + position);
                }
            }
        }
    }

    @Test
    void aShelfTheSourceStartsOverWritesNoPositionAgain() throws InterruptedException {
        List<String> whole;
        try (ConnectorCase engineCase = ConnectorCase.of()) {
            engineCase.source().script(catalog().pageSize(1)::answer);
            engineCase.run(TEXT).assertCompleted();
            whole = engineCase.positions(TOPIC);
        }
        // stopped within the shelf fiction, after its first page, whose links the catalog then refuses: the shelf is
        // listed again from its start
        for (int stop = 2; stop <= 3; stop++) {
            try (ConnectorCase engineCase = ConnectorCase.of()) {
                CatalogSource catalog = catalog().pageSize(1);
                engineCase.source().script(catalog::answer);
                engineCase.run(TEXT, RefusingContentStore.refusingFrom(engineCase.store(), TOPIC, whole.get(stop)));
                catalog.expire("fiction");
                engineCase.run(TEXT).assertCompleted();
                assertEquals(whole, engineCase.positions(TOPIC), "stopped at " + whole.get(stop));
                // the walk record of the batch the shelf started over in names it
                JsonNode restart = engineCase.messages(TOPIC + "-pages").stream()
                        .map(message -> json(message.contents().get("mark")).path("restarts"))
                        .filter(JsonNode::isArray).findFirst().orElseThrow().get(0);
                assertEquals("shelf:fiction", restart.path("part").asText());
                assertEquals("catalog.reset", restart.path("code").asText());
            }
        }
    }

    @Test
    void aCheckpointBoundsWhatARunReads() throws InterruptedException {
        List<String> whole;
        try (ConnectorCase engineCase = ConnectorCase.of()) {
            engineCase.source().script(catalog().pageSize(1)::answer);
            engineCase.run(TEXT).assertCompleted();
            whole = engineCase.positions(TOPIC);
        }
        for (String position : whole) {
            try (ConnectorCase engineCase = ConnectorCase.of()) {
                // a checkpoint after every walk record, each part a record of its own
                engineCase.configure("data.collector.walk.checkpoint-records", "1")
                        .configure("data.collector.walk.checkpoint-bytes", "10");
                CatalogSource catalog = catalog().pageSize(1);
                engineCase.source().script(catalog::answer);
                engineCase.run(TEXT, RefusingContentStore.refusingFrom(engineCase.store(), TOPIC, position));
                engineCase.run(TEXT).assertCompleted();
                assertEquals(whole, engineCase.positions(TOPIC), "stopped at " + position);

                catalog.book("history", "gallic-wars", 1);
                engineCase.run(TEXT).assertCompleted();
                assertEquals("book:history/gallic-wars:1", engineCase.positions(TOPIC).getLast());
                assertEquals(whole.size() + 1, engineCase.positions(TOPIC).size());
            }
        }
    }

    @Test
    void theStreamIsTheSameOnOneThreadAndOnMany() throws InterruptedException {
        List<List<String>> streams = new ArrayList<>();
        for (int threads : new int[]{1, 2, 4}) {
            try (ConnectorCase engineCase = ConnectorCase.of()) {
                engineCase.configure("data.collector.worker.threads", String.valueOf(threads));
                CatalogSource catalog = catalog();
                engineCase.source().script(request -> catalog.answer(request).after(java.time.Duration.ofMillis(
                        request.path().endsWith("/content") ? (request.path().length() * 7L) % 20 : 0)));
                engineCase.run(TEXT).assertCompleted();
                streams.add(engineCase.positions(TOPIC));
            }
        }
        assertEquals(streams.getFirst(), streams.get(1));
        assertEquals(streams.getFirst(), streams.get(2));
    }

    // a probe's run with a walk, which fails with a code of dc's
    private Ending probe(SpecificationCase engineCase, Walk walk) throws InterruptedException {
        ProbeConnector.walk(walk);
        engineCase.source().script(request -> ScriptedSource.Answer.json("{}"));
        return engineCase.run(PROBE);
    }

    private void assertRefused(Walk walk, String code) throws InterruptedException {
        try (ConnectorCase engineCase = ConnectorCase.of()) {
            Ending ending = probe(engineCase, walk);
            assertEquals(RunStatus.FAILED, ending.status(), code);
            assertTrue(ending.causes().stream().anyMatch(cause -> cause.contains(code)), ending.causes().toString());
            assertEquals(List.of(), engineCase.positions("probe"));
        }
    }

    // the failure of a walk reaches the server's log and GET /health whole, with every cause and its message: a
    // connector's cause may quote the source's document, so the run's failure tells the class of each, and the reason
    // of a WalkFailedException alone
    @Test
    void theMessageOfAWalksFailureIsNotInTheRunsFailure() throws InterruptedException {
        String marker = "MARKER-" + java.util.UUID.randomUUID();
        List<Walk> walks = List.of(
                context -> {
                    throw new WalkFailedException("The answer is not JSON", new IllegalArgumentException(marker));
                },
                context -> {
                    throw new IllegalStateException(marker);
                },
                context -> {
                    try {
                        context.send(Ask.get("https://elsewhere.test/a"));
                    } catch (RuntimeException refused) {
                        throw new IllegalStateException(marker, refused);
                    }
                });
        List<String> told = List.of("io.descoped.dc.api.connector.WalkFailedException: The answer is not JSON"
                + " <- java.lang.IllegalArgumentException", "java.lang.IllegalStateException", "connector.origin");
        for (int i = 0; i < walks.size(); i++) {
            try (ConnectorCase engineCase = ConnectorCase.of()) {
                Ending ending = probe(engineCase, walks.get(i));
                assertEquals(RunStatus.FAILED, ending.status());
                java.io.StringWriter trace = new java.io.StringWriter();
                ending.failure().printStackTrace(new java.io.PrintWriter(trace));
                assertFalse(trace.toString().contains(marker), trace.toString());
                assertTrue(trace.toString().contains(told.get(i)), trace.toString());
            }
        }
    }

    @Test
    void anAskGoesOnlyToTheSourcesOrigin() throws InterruptedException {
        assertRefused(context -> context.send(Ask.get("https://elsewhere.test/a")), "connector.origin");
        assertRefused(context -> context.send(Ask.get("https://source.test:8443/a")), "connector.origin");
        try (ConnectorCase engineCase = ConnectorCase.of()) {
            probe(engineCase, context -> {
                assertEquals(200, context.send(Ask.get("/relative?x=1")).status());
                assertEquals(200, context.send(Ask.get("https://source.test/absolute")).status());
                assertEquals(200, context.send(Ask.head("/head")).status());
                assertEquals(200, context.send(Ask.post("/post", "{\"a\":1}".getBytes(StandardCharsets.UTF_8),
                        "application/json").header("X-Mine", "${secret.read()}")).status());
            }).assertCompleted();
            List<ScriptedSource.Received> requests = engineCase.source().requests();
            assertEquals(List.of("GET /relative?x=1", "GET /absolute", "HEAD /head", "POST /post"),
                    requests.stream().map(ScriptedSource.Received::line).toList());
            // a value of the walk is never read as a template
            assertEquals("${secret.read()}", requests.getLast().header("X-Mine"));
            assertEquals("{\"a\":1}", requests.getLast().bodyText());
        }
    }

    @Test
    void aDocumentLargerThanAMessageIsDownloadedToAFileAndStoredInParts() throws InterruptedException {
        String document = "0123456789".repeat(250);
        try (ConnectorCase engineCase = ConnectorCase.of()) {
            engineCase.configure("data.collector.http.max-body-bytes", "1000");
            AtomicReference<String> seen = new AtomicReference<>();
            ProbeConnector.walk(context -> {
                assertEquals(1000, context.maxBodyBytes());
                try (Download download = context.download(Ask.get("/big"))) {
                    seen.set(download.status() + " " + download.size() + " " + download.parts());
                    for (int part = 0; part < download.parts(); part++) {
                        StreamSlot slot = context.expect(part == 0 ? "doc" : "doc/part/" + part);
                        slot.document("content", download.part(part));
                        slot.done();
                    }
                }
                context.commit(PartChanges.none());
            });
            engineCase.source().script(request -> ScriptedSource.Answer.text(200, document));
            engineCase.run(PROBE).assertCompleted();
            assertEquals("200 2500 3", seen.get());
            List<Message> messages = engineCase.messages("probe");
            assertEquals(List.of("doc", "doc/part/1", "doc/part/2"), messages.stream().map(Message::position).toList());
            assertEquals(document, String.join("", messages.stream().map(message -> message.text("content")).toList()));
        }
    }

    @Test
    void aDownloadIsHeldToTheMostOfAStreamsFile() throws InterruptedException {
        try (ConnectorCase engineCase = ConnectorCase.of()) {
            engineCase.configure("data.collector.http.max-stream-bytes", "2000");
            ProbeConnector.walk(context -> {
                try (var _ = context.download(Ask.get("/big"))) {
                    throw new AssertionError("a body over the most of a stream's file is not given");
                }
            });
            engineCase.source().script(request -> ScriptedSource.Answer.text(200, "x".repeat(2500)));
            Ending ending = engineCase.run(PROBE);
            assertEquals(RunStatus.FAILED, ending.status());
            assertTrue(ending.causes().stream().anyMatch(cause -> cause.contains("response.too-large")),
                    ending.causes().toString());
            assertEquals(List.of(), engineCase.positions("probe"));
        }
    }

    @Test
    void anAskCarriesNoCredentialOfItsOwn() throws InterruptedException {
        for (String header : List.of("Authorization", "cookie", "Proxy-Authorization", "Host")) {
            assertRefused(context -> context.send(Ask.get("/a").header(header, "x")), "connector.header");
        }
        // a post's content type is the one its ask gives with the body
        Ask post = Ask.post("/a", new byte[1], "application/json");
        assertThrows(IllegalArgumentException.class, () -> post.header("content-type", "text/plain"));
    }

    @Test
    void aSettingTheWalkPutsInAUrlOrAHeaderIsMaskedInTheLogsAndTheManifest() throws InterruptedException {
        String value = "tag-7c41e2";
        String text = TEXT.replace("files up to 1 MB", "files up to 1 MB\n    tag(setting 'catalog.tag')");
        try (CapturedLog log = CapturedLog.open("io.descoped.dc.core.engine", "io.descoped.dc.core.connector");
             ConnectorCase engineCase = ConnectorCase.of()) {
            engineCase.configure("data.collector.settings.catalog.tag", value);
            CatalogSource catalog = catalog();
            // the listing of the shelves, with the tag in its path, is answered 503 once: dc logs its URL
            engineCase.source().script(request -> request.path().endsWith("/shelves") && request.repeat() == 0
                    ? ScriptedSource.Answer.json(503, "{}") : catalog.answer(request));
            engineCase.source().answerHeaders(request -> request.path().endsWith("/shelves")
                    && request.repeat() == 0 ? Map.of("Retry-After", "0") : Map.of());
            engineCase.run(text).assertCompleted();
            assertEquals("/tags/" + value + "/shelves", engineCase.source().requests().getFirst().path());
            assertTrue(log.lines().stream().anyMatch(line -> line.contains("/tags/****/shelves")), log.lines()
                    .toString());
            assertTrue(log.lines().stream().noneMatch(line -> line.contains(value)));
            // the manifest masks the header, as it masks a request function's that reads a setting; its URL keeps
            // what the source was asked, as a request function's does
            List<String> tags = new ArrayList<>();
            for (Message message : engineCase.messages(TOPIC)) {
                json(message.text("manifest.json").getBytes(StandardCharsets.UTF_8)).findValues("request-headers")
                        .forEach(headers -> tags.add(headers.path("X-Catalog-Tag").asText()));
            }
            assertFalse(tags.isEmpty());
            assertTrue(tags.stream().allMatch("****"::equals), tags.toString());
        }
    }

    @Test
    void aRefusalStopsTheWalkForGoodEvenWhenTheWalkCatchesIt() throws InterruptedException {
        List<Throwable> after = new ArrayList<>();
        try (ConnectorCase engineCase = ConnectorCase.of()) {
            Ending ending = probe(engineCase, context -> {
                try {
                    context.expect(" ");
                } catch (RuntimeException _) {
                    // the walk goes on, as a broken walk would
                }
                for (Runnable call : List.<Runnable>of(() -> note(context.expect("b"), "b"),
                        () -> context.commit(PartChanges.none()), () -> context.tasks().close())) {
                    try {
                        call.run();
                    } catch (RuntimeException e) {
                        after.add(e);
                    }
                }
                try {
                    context.send(Ask.get("/a"));
                } catch (RuntimeException e) {
                    after.add(e);
                }
            });
            assertEquals(RunStatus.FAILED, ending.status());
            assertTrue(ending.causes().stream().anyMatch(cause -> cause.contains("connector.position")),
                    ending.causes().toString());
            assertEquals(4, after.size());
            assertTrue(after.stream().allMatch(e -> e.getMessage().contains("connector.position")), after.toString());
            // nothing was sent and nothing written after the refusal: no commit, no checkpoint, no end of the pass
            assertEquals(List.of(), engineCase.source().requests());
            assertEquals(List.of(), engineCase.positions("probe"));
            List<String> kinds = new ArrayList<>();
            for (Message message : engineCase.messages("probe-pages")) {
                kinds.add(json(message.position().getBytes(StandardCharsets.UTF_8)).path("kind").asText());
            }
            assertEquals(List.of("pass"), kinds);
        }
    }

    @Test
    void theLimitStopsTheWalkForGoodEvenWhenTheWalkCatchesIt() throws InterruptedException {
        AtomicReference<Throwable> after = new AtomicReference<>();
        try (ConnectorCase engineCase = ConnectorCase.of()) {
            engineCase.limit(1);
            Ending ending = probe(engineCase, context -> {
                note(context.expect("a"), "a");
                try {
                    context.expect("b");
                } catch (RuntimeException _) {
                    // the walk goes on
                }
                try {
                    context.commit(PartChanges.none());
                } catch (RuntimeException e) {
                    after.set(e);
                }
            });
            ending.assertCompleted();
            assertNotNull(after.get(), "the commit after the limit is refused");
            List<String> kinds = new ArrayList<>();
            for (Message message : engineCase.messages("probe-pages")) {
                kinds.add(json(message.position().getBytes(StandardCharsets.UTF_8)).path("kind").asText());
            }
            // the pass goes on in the next run: no checkpoint, no end
            assertEquals(List.of("pass"), kinds);
        }
    }

    // a run under the limit after one that reached it goes on: the places of the batch an earlier run of the pass
    // wrote, which the walk asks for again before its first commit, are no entries of the limit, so the second run
    // writes c and d, which the first did not reach
    @Test
    void aLimitedRunAfterALimitedRunWritesWhatFollows() throws InterruptedException {
        Walk walk = context -> {
            for (String position : List.of("a", "b", "c", "d")) {
                note(context.expect(position), position);
            }
            context.commit(PartChanges.none());
        };
        try (ConnectorCase engineCase = ConnectorCase.of()) {
            engineCase.limit(2);
            probe(engineCase, walk).assertCompleted();
            assertEquals(List.of("a", "b"), engineCase.positions("probe"));

            probe(engineCase, walk).assertCompleted();

            assertEquals(List.of("a", "b", "c", "d"), engineCase.positions("probe"));
        }
    }

    // a stop after the pass's last checkpoint and before its end: the places the walk asked for after its last commit
    // are in the stream, and the run that goes on in the pass asks for them again and writes none of them twice
    @Test
    void aStopBeforeTheEndOfAPassWritesNoPlaceTwice() throws InterruptedException {
        try (ConnectorCase engineCase = ConnectorCase.of()) {
            ProbeConnector.walk(context -> {
                note(context.expect("a"), "a");
                note(context.expect("b"), "b");
            });
            engineCase.source().script(request -> ScriptedSource.Answer.json("{}"));
            Ending stopped = engineCase.run(PROBE, refusingTheEnd(engineCase.store()));
            assertEquals(RunStatus.FAILED, stopped.status(), stopped.causes()::toString);
            assertEquals(List.of("a", "b"), engineCase.positions("probe"));

            engineCase.run(PROBE).assertCompleted();

            assertEquals(List.of("a", "b"), engineCase.positions("probe"));
        }
    }

    // a store that refuses to write the end record of a pass to the page topic
    private static ContentStore refusingTheEnd(ContentStore store) {
        return (ContentStore) Proxy.newProxyInstance(ContentStore.class.getClassLoader(),
                new Class<?>[]{ContentStore.class}, (proxy, method, args) -> {
                    if ("addPaginationDocument".equals(method.getName()) && args[1] instanceof String position
                            && position.contains("\"kind\":\"end\"")) {
                        throw new IllegalStateException("refused the end record");
                    }
                    try {
                        return method.invoke(store, args);
                    } catch (InvocationTargetException e) {
                        throw e.getCause();
                    }
                });
    }

    @Test
    void aGroupOfWorkLeftOpenIsClosedAndFailsTheRun() throws InterruptedException {
        AtomicReference<Boolean> cancelled = new AtomicReference<>(false);
        CountDownLatch started = new CountDownLatch(1);
        assertRefused(context -> {
            WalkTasks tasks = context.tasks();
            tasks.fork(() -> {
                started.countDown();
                try {
                    Thread.sleep(60_000);
                } catch (InterruptedException e) {
                    cancelled.set(true);
                    throw e;
                }
            });
            started.await();
        }, "connector.open-group");
        assertTrue(cancelled.get(), "the work of the group left open is cancelled");
        // a group a piece of work leaves open is closed when the piece ends
        assertRefused(context -> {
            try (WalkTasks tasks = context.tasks()) {
                tasks.fork(() -> context.tasks().fork(() -> {
                    // nothing
                }));
                tasks.join();
            }
        }, "connector.open-group");
    }

    @Test
    void aPositionAskedForAgainInThePassIsWrittenOnceAtItsFirstPlace() throws InterruptedException {
        try (ConnectorCase engineCase = ConnectorCase.of()) {
            List<Boolean> repeated = new ArrayList<>();
            probe(engineCase, context -> {
                for (String position : List.of("a", "a")) {
                    StreamSlot slot = context.expect(position);
                    repeated.add(slot.repeated());
                    note(slot, repeated.size() == 1 ? "first" : "again in the batch");
                }
                context.commit(PartChanges.none());
                for (String position : List.of("b", "a")) {
                    StreamSlot slot = context.expect(position);
                    repeated.add(slot.repeated());
                    note(slot, position);
                }
                context.commit(PartChanges.none());
            }).assertCompleted();
            assertEquals(List.of(false, true, false, true), repeated);
            List<Message> messages = engineCase.messages("probe");
            assertEquals(List.of("a", "b"), messages.stream().map(Message::position).toList());
            assertEquals("\"first\"", messages.getFirst().text("note"));
        }
    }

    private static void note(StreamSlot slot, String note) {
        slot.record("note", ("\"" + note + "\"").getBytes(StandardCharsets.UTF_8));
        slot.done();
    }

    @Test
    void aPlaceAndACommitKeepTheirRules() throws InterruptedException {
        assertRefused(context -> context.expect(" ").done(), "connector.position");
        assertRefused(context -> context.commit(PartChanges.none().put("user@example.com", "{}")), "connector.part");
        assertRefused(context -> context.commit(PartChanges.none().put("a part", "{}")), "connector.part");
        assertRefused(context -> context.commit(PartChanges.none().put("part", "{not json")), "connector.state");
        assertRefused(context -> context.commit(PartChanges.none().put("part",
                "\"" + "x".repeat(70_000) + "\"")), "connector.state");
        assertRefused(context -> context.expect("open"), "connector.open-slot");
        assertRefused(context -> context.restarted("part", "probe.other"), "connector.unknown-code");
    }

    @Test
    void thePlacesTheCommitsAndTheRestartsAreTheWalksThreads() throws InterruptedException {
        assertRefused(context -> {
            try (WalkTasks tasks = context.tasks()) {
                tasks.fork(() -> context.expect("a").done());
                tasks.join();
            }
        }, "connector.thread");
        assertRefused(context -> {
            try (WalkTasks tasks = context.tasks()) {
                tasks.fork(() -> context.commit(PartChanges.none()));
                tasks.join();
            }
        }, "connector.thread");
    }

    @Test
    void aWalkStoresOnlyWhatDcGaveIt() throws InterruptedException {
        AtomicReference<Throwable> refused = new AtomicReference<>();
        try (ConnectorCase engineCase = ConnectorCase.of()) {
            probe(engineCase, context -> {
                StreamSlot slot = context.expect("a");
                Answer forged = new Answer() {
                    @Override
                    public int status() {
                        return 200;
                    }

                    @Override
                    public Map<String, List<String>> headers() {
                        return Map.of();
                    }

                    @Override
                    public Optional<String> header(String name) {
                        return Optional.empty();
                    }

                    @Override
                    public byte[] body() {
                        return new byte[0];
                    }

                    @Override
                    public String contentType() {
                        return null;
                    }

                    @Override
                    public FetchInfo info() {
                        return null;
                    }
                };
                refused.set(assertThrows(IllegalArgumentException.class, () -> slot.document("doc", forged)));
                assertThrows(IllegalArgumentException.class, () -> slot.record("manifest.json", new byte[1]));
                Template notInTheBlock = new Template("${x}");
                assertThrows(IllegalArgumentException.class, () -> context.fill(notInTheBlock));
                assertThrows(IllegalArgumentException.class, () -> context.configuration(" "));
                slot.record("record", "{}".getBytes(StandardCharsets.UTF_8));
                slot.done();
                assertThrows(IllegalStateException.class, () -> slot.record("late", new byte[1]));
                context.commit(PartChanges.none().put("part:1", "{\"a\": 1}"));
                assertEquals(Optional.of("{\"a\":1}"), context.state().part("part:1"));
                assertEquals(List.of("part:1"), context.state().parts());
                assertEquals(1, context.state().pass());
                assertFalse(context.state().resumed());
            }).assertCompleted();
            assertEquals(List.of("a"), engineCase.positions("probe"));
        }
        assertTrue(refused.get().getMessage().contains("did not return"));
    }

    @Test
    void aWalkFillsTheValuesOfItsBlockAndReadsItsOwnConfiguration() throws InterruptedException {
        try (ConnectorCase engineCase = ConnectorCase.of()) {
            engineCase.configure("data.collector.connector.probe.page-size", "50")
                    .configure("data.collector.connector.other.page-size", "60");
            AtomicReference<String> note = new AtomicReference<>();
            AtomicReference<Optional<String>> pageSize = new AtomicReference<>();
            AtomicReference<Optional<String>> other = new AtomicReference<>();
            Walk walk = context -> {
                note.set(context.fill(ProbeConnector.note()));
                pageSize.set(context.configuration("page-size"));
                other.set(context.configuration("timeout"));
            };
            probe(engineCase, walk).assertCompleted();
            assertEquals("first", note.get());
            assertEquals(Optional.of("50"), pageSize.get());
            assertEquals(Optional.empty(), other.get());
        }
    }
}
