package io.descoped.dc.core;

import io.descoped.dc.core.engine.MarkValues;
import io.descoped.dc.core.engine.RecordPosition;
import io.descoped.dc.core.executor.WorkerStatus;
import io.descoped.dc.test.server.TestServer;
import io.descoped.dc.test.server.TestServerExtension;
import io.descoped.dc.testkit.simulator.ScriptedSource.Answer;
import io.descoped.dc.testkit.simulator.ScriptedSource.Received;
import io.descoped.dc.testkit.Ending;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.extension.ExtendWith;

import javax.inject.Inject;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/*
 * Pins of the page mark a feed keeps in <topic>-pages, and of when a later run resumes from it: the values of the
 * mark are the feed's own parameters, by their values, except those under a secret name (a parameter of a secret name,
 * and one a header of a secret name reads). The same feed with other such values starts over; with the same, it
 * resumes, also when a secret changed. Each test is the text of a specification (EngineCase) against a source it scripts.
 *
 * The feed's pages: page 0 and page 1 have one item each and the next page; page 2 has none, which ends the stream.
 */
@ExtendWith(TestServerExtension.class)
class PageMarkPinsTest {

    static final String TOPIC = "marks";
    static final String GET = "GET ";

    // a feed called with the folder of the list's answer
    static final String CALLED = """
            specification MARKS "called" {
              uses api 1, jq 1
              topic "marks"

              get folders "https://source.test/folders" {
                call files(folder = jq '.folder')
              }

              feed files(folder) "https://source.test/${folder}/files?page=${page}" {
                start page = 0
                items jq '.items[]' key jq '.id' {
                  store item
                }
                next page = jq '.next'
              }
            }
            """;

    // a feed whose folder is a parameter of the specification, a key of the configuration by default
    static final String CONFIGURED = """
            specification MARKS "configured" {
              uses api 1, jq 1
              topic "marks"
              parameter folder = setting 'folder'

              feed files "https://source.test/${folder}/files?page=${page}" {
                start page = 0
                items jq '.items[]' key jq '.id' {
                  store item
                }
                next page = jq '.next'
              }
            }
            """;

    // a feed that sends a secret: a parameter of a secret name in its URL, and a parameter that a header of a secret
    // name reads; the task gives the secrets
    static final String SECRET = """
            specification MARKS "secret" {
              uses api 1, jq 1
              topic "marks"
              parameter givenKey        = ""
              parameter givenCredential = ""

              get folders "https://source.test/folders" {
                call files(apiKey = givenKey, credential = givenCredential)
              }

              feed files(apiKey, credential) "https://source.test/a/files?page=${page}&key=${apiKey}" {
                header Authorization = "Bearer ${credential}"
                start page = 0
                items jq '.items[]' key jq '.id' {
                  store item
                }
                next page = jq '.next'
              }
            }
            """;

    @Inject
    TestServer testServer;

    // the folders list answers the folder of the reference; a folder's pages are as the class says
    static Answer source(Received request, AtomicReference<String> folder) {
        if ("/folders".equals(request.path())) {
            return Answer.json("{\"folder\": \"" + folder.get() + "\"}");
        }
        String name = request.path().split("/")[1];
        int page = Integer.parseInt(request.query("page"));
        if (page >= 2) {
            return Answer.json("{\"items\": []}");
        }
        return Answer.json("{\"items\": [{\"id\": \"%s%d\"}], \"next\": %d}".formatted(name, page, page + 1));
    }

    static List<String> files(String folder, int... pages) {
        return Arrays.stream(pages).mapToObj(page -> GET + "/" + folder + "/files?page=" + page).toList();
    }

    // a run that completes; the requests it sent, the source's lines cleared before it
    static List<String> run(EngineCase engineCase, String text) throws InterruptedException {
        int before = engineCase.source().lines().size();
        Ending ending = engineCase.run(text);
        assertEquals(WorkerStatus.COMPLETED, ending.status(), ending.causes()::toString);
        List<String> lines = engineCase.source().lines();
        return lines.subList(before, lines.size()).stream()
                .map(line -> line.replaceAll("&key=[^ ]*", ""))
                .toList();
    }

    // the same feed called with the same argument resumes from its mark: the second run asks for page 2 only; called
    // with another, it is another feed and starts over at page 0
    @Test
    @Timeout(120)
    void thatAFeedResumesForTheSameArgumentAndStartsOverForAnother() throws Exception {
        try (EngineCase engineCase = EngineCase.of(testServer)) {
            AtomicReference<String> folder = new AtomicReference<>("a");
            engineCase.source().script(request -> source(request, folder));

            List<String> first = run(engineCase, CALLED);
            List<String> again = run(engineCase, CALLED);
            folder.set("b");
            List<String> other = run(engineCase, CALLED);

            assertEquals(concat(List.of(GET + "/folders"), files("a", 0, 1, 2)), first);
            assertEquals(concat(List.of(GET + "/folders"), files("a", 2)), again);
            assertEquals(concat(List.of(GET + "/folders"), files("b", 0, 1, 2)), other);
            assertEquals(List.of("a0", "a1", "b0", "b1"), engineCase.positions(TOPIC));
        }
    }

    // only the feed's own parameters count: a parameter of the specification, and the key of ENV its default reads,
    // do not, so a run with another folder on the same topic resumes the feed as the same (before, a key of ENV or a
    // variable the URL read counted, and the feed started over). The mark is that of a feed with no parameter
    @Test
    @Timeout(120)
    void thatAParameterOfTheSpecificationDoesNotCountInTheMark() throws Exception {
        try (EngineCase engineCase = EngineCase.of(testServer)) {
            engineCase.source().script(request -> source(request, new AtomicReference<>()));

            engineCase.settings().configure("spec.folder", "a");
            List<String> first = run(engineCase, CONFIGURED);
            List<String> again = run(engineCase, CONFIGURED);
            engineCase.settings().configure("spec.folder", "b");
            List<String> other = run(engineCase, CONFIGURED);

            assertEquals(files("a", 0, 1, 2), first);
            assertEquals(files("a", 2), again);
            assertEquals(files("b", 2), other);
            String none = MarkValues.hash(Map.of());
            PageRecords.pages(engineCase.store(), TOPIC)
                    .forEach(mark -> assertEquals(none, mark.get("values").asText(), mark::toString));
        }
    }

    // a secret is no value of the mark: a parameter of a secret name and one a header of a secret name reads do not
    // count, so a new credential and a new key resume the feed, and the mark is that of a feed with no parameter
    @Test
    @Timeout(120)
    void thatASecretDoesNotChangeTheMark() throws Exception {
        try (EngineCase engineCase = EngineCase.of(testServer)) {
            engineCase.source().script(request -> source(request, new AtomicReference<>()));

            engineCase.settings().parameter("givenCredential", "first-credential").parameter("givenKey", "first-key");
            List<String> first = run(engineCase, SECRET);
            List<String> marks = PageRecords.pages(engineCase.store(), TOPIC).stream()
                    .map(mark -> mark.get("values").asText()).toList();
            engineCase.settings().parameter("givenCredential", "second-credential").parameter("givenKey", "second-key");
            List<String> again = run(engineCase, SECRET);

            assertEquals(concat(List.of(GET + "/folders"), files("a", 0, 1, 2)), first);
            assertEquals(concat(List.of(GET + "/folders"), files("a", 2)), again);
            assertEquals(2, marks.size());
            String none = MarkValues.hash(Map.of());
            marks.forEach(values -> assertEquals(none, values));
        }
    }

    // a secret follows its value through a call: the feed's parameter credential is given the value of a parameter
    // that reads a setting, so it is secret in the feed and does not count; a new secret resumes the feed
    @Test
    @Timeout(120)
    void thatAnArgumentThatReadsASecretDoesNotChangeTheMark() throws Exception {
        String text = """
                specification MARKS "a secret argument" {
                  uses api 1, jq 1
                  topic "marks"
                  parameter apiKey = setting 'api.key'

                  get folders "https://source.test/folders" {
                    call files(credential = apiKey)
                  }

                  feed files(credential) "https://source.test/a/files?page=${page}&key=${credential}" {
                    start page = 0
                    items jq '.items[]' key jq '.id' {
                      store item
                    }
                    next page = jq '.next'
                  }
                }
                """;
        try (EngineCase engineCase = EngineCase.of(testServer)) {
            engineCase.source().script(request -> source(request, new AtomicReference<>()));

            engineCase.settings().configure("spec.api.key", "first-key");
            List<String> first = run(engineCase, text);
            List<String> marks = PageRecords.pages(engineCase.store(), TOPIC).stream()
                    .map(mark -> mark.get("values").asText()).toList();
            engineCase.settings().configure("spec.api.key", "second-key");
            List<String> again = run(engineCase, text);

            assertEquals(concat(List.of(GET + "/folders"), files("a", 0, 1, 2)), first);
            assertEquals(concat(List.of(GET + "/folders"), files("a", 2)), again);
            String none = MarkValues.hash(Map.of());
            marks.forEach(values -> assertEquals(none, values));
        }
    }

    // a parameter of the feed that is not secret counts: the mark of a feed called with a folder is not that of a
    // feed with no parameter
    @Test
    @Timeout(120)
    void thatAParameterOfTheFeedThatIsNotSecretCountsInTheMark() throws Exception {
        try (EngineCase engineCase = EngineCase.of(testServer)) {
            engineCase.source().script(request -> source(request, new AtomicReference<>("a")));

            run(engineCase, CALLED);
            List<String> marks = PageRecords.pages(engineCase.store(), TOPIC).stream()
                    .map(mark -> mark.get("values").asText()).toList();

            assertNotEquals(MarkValues.hash(Map.of()), marks.getFirst());
            assertEquals(MarkValues.hash(Map.of("folder", "a")), marks.getFirst());
        }
    }

    // the paging values are in the record's mark, not its position: a next value longer than a position of the store
    // may be is kept, the feed goes on from it, and no position of the page topic holds it
    @Test
    @Timeout(120)
    void thatAPagingValueLongerThanAPositionIsKeptInTheMark() throws Exception {
        try (EngineCase engineCase = EngineCase.of(testServer)) {
            String token = "t".repeat(2500);
            engineCase.source().script(request -> "first".equals(request.query("token"))
                    ? Answer.json("{\"items\": [{\"id\": \"1\"}], \"next\": \"" + token + "\"}")
                    : Answer.json("{\"items\": [{\"id\": \"2\"}]}"));

            Ending ending = engineCase.run("""
                    specification MARKS "long" {
                      uses api 1, jq 1
                      topic "marks"

                      feed files "https://source.test/files?token=${token}" {
                        start token = "first"
                        items jq '.items[]' key jq '.id' {
                          store item
                        }
                        next token = jq '.next'
                      }
                    }
                    """);

            assertEquals(WorkerStatus.COMPLETED, ending.status(), ending.causes()::toString);
            assertEquals(List.of("1", "2"), engineCase.positions(TOPIC));
            List<PageRecords> records = PageRecords.of(engineCase.store(), TOPIC);
            assertEquals(List.of(token, token), records.stream()
                    .filter(record -> RecordPosition.PAGE.equals(record.position().kind()))
                    .map(record -> record.mark().get(record.mark().get("next").isNull() ? "page" : "next").asText())
                    .toList());
            assertTrue(records.stream().noneMatch(record -> record.position().position().contains("ttt")),
                    "no position holds a paging value");
        }
    }

    static List<String> concat(List<String> first, List<String> second) {
        return Stream.concat(first.stream(), second.stream()).toList();
    }
}
