package io.descoped.dc.core;

import io.descoped.dc.core.TestProcessors.ReturnNextPagePosition;
import io.descoped.dc.core.executor.WorkerStatus;
import io.descoped.dc.core.metrics.MetricSamples;
import io.descoped.dc.test.server.TestServer;
import io.descoped.dc.test.server.TestServerExtension;
import io.descoped.dc.testkit.simulator.ScriptedSource.Answer;
import io.descoped.dc.testkit.simulator.ScriptedSource.Received;
import io.descoped.dc.testkit.Ending;
import io.descoped.dc.testkit.Message;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.extension.ExtendWith;

import javax.inject.Inject;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.TreeSet;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/*
 * Runs of a GET: a process step, a page of entries each with its own document, an empty feed, a request timeout of
 * zero, a 404 accepted by its body, retry while, a feed cut by its entry limit and resumed, and a feed whose
 * entries fan out in batches. Each run is the text of a specification (EngineCase) against a feed the test scripts
 * (feed below), as the test server's mock feed answers. The processor of the process step is
 * TestProcessors$ReturnNextPagePosition.
 */
@ExtendWith(TestServerExtension.class)
class GetTest {

    static final String TOPIC = "get";
    static final String XML = "application/xml";
    static final String ACCEPT = "Accept";
    static final String FROM_POSITION = "fromPosition";
    static final String NEXT_POSITION = "nextPosition";
    static final String EVENTS = "/events";
    static final String EVENT_DOC = "event-doc";
    static final String ENTRY = "entry";
    static final String LIST = "GET /events?position=1&pageSize=1&json";
    // an entry is stored as the XPath split serializes it again (A4), with a declaration
    static final String XML_DECLARATION = "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"no\"?>";
    static final String NOT_FOUND = "<feil><kode>SM-002</kode></feil>";

    // a feed from position 1, its pages kept, each entry stored with its event document. The blank: the page size
    static final String PAGES_SPECIFICATION = """
            specification test "getPage" {
              uses api 1, jq 1, xpath 1, regex 1
              topic "get"
              source "https://source.test" {
                header accept = "application/xml"
              }

              feed page-loop "https://source.test/events?position=${fromPosition}&pageSize=%s" {
                accept 200..299
                start fromPosition = 1
                items xpath '/feed/entry' key xpath '/entry/id' {
                  store entry
                  call event-doc(eventId = xpath '/entry/event-id')
                }
                next fromPosition = xpath '/feed/link[@rel="next"]/@href' | regex '(?<=[?&]position=)[^&]*'
              }

              get event-doc(eventId) "https://source.test/events/${eventId}?type=event" {
                store event-doc
              }
            }
            """;

    @Inject
    TestServer testServer;

    @AfterAll
    static void afterAll() {
        System.out.printf("%s%n", MetricSamples.text());
    }

    // the feed, as the test server's mock feed: /events?position=p&pageSize=n gives the entries p to p + n - 1, each
    // with its event id (its id + 1000), and a link to the next page, while p is below the feed's end; from the end on
    // it gives no entry, the link still there. /events/{eventId} is the entry's event document. To a request with
    // ?json the feed answers a JSON list of the entries
    static Answer feed(Received request, int end) {
        if (request.path().startsWith(EVENTS + "/")) {
            return Answer.xml("<event><event-id>" + request.path().substring(EVENTS.length() + 1) + "</event-id></event>");
        }
        if (!EVENTS.equals(request.path())) {
            return Answer.json("{}");
        }
        int position = Integer.parseInt(request.query("position"));
        int pageSize = Integer.parseInt(request.query("pageSize"));
        List<Integer> ids = position < end ? IntStream.range(position, position + pageSize).boxed().toList() : List.of();
        if (request.query("json") != null) {
            return Answer.json(ids.stream().map(id -> "{\"id\": \"" + id + "\"}").collect(Collectors.joining(", ", "[", "]")));
        }
        return Answer.xml(ids.stream()
                .map(id -> "<entry><id>" + id + "</id><event-id>" + (id + 1000) + "</event-id></entry>")
                .collect(Collectors.joining("", "<feed><link rel=\"next\" href=\"https://source.test/events?position="
                        + (position + pageSize) + "&amp;pageSize=" + pageSize + "\"/>", "</feed>")));
    }

    static List<String> range(int first, int last) {
        return IntStream.rangeClosed(first, last).mapToObj(String::valueOf).toList();
    }

    // the class of the outermost failure
    static String outermost(Ending ending) {
        String cause = ending.causes().getFirst();
        return cause.substring(0, cause.indexOf(':'));
    }

    // the processor's output, the position after the last entry of the list, is passed on by the call after it
    @Test
    @Timeout(120)
    void thatAProcessorsOutputReachesTheStepAfterIt() throws Exception {
        try (EngineCase engineCase = EngineCase.of(testServer)) {
            engineCase.source().script(request -> feed(request, 25));
            engineCase.settings().processor(ReturnNextPagePosition.class).parameter(FROM_POSITION, 1);
            Ending ending = engineCase.run("""
                    specification test "getList" {
                      uses api 1
                      topic "get"
                      parameter fromPosition = 0

                      get list "https://source.test/events?position=${fromPosition}&pageSize=10&json" {
                        process "io.descoped.dc.core.TestProcessors$ReturnNextPagePosition" yields nextPosition
                        call next(nextPosition)
                      }

                      get next(nextPosition) "https://source.test/next?position=${nextPosition}" {
                      }
                    }
                    """);

            assertEquals(WorkerStatus.COMPLETED, ending.status());
            assertEquals(List.of("GET /events?position=1&pageSize=10&json", "GET /next?position=11"), engineCase.source().lines());
        }
    }

    // a process step whose output lacks a name it yields fails the run, and the step after it does not run; every
    // name must be there, and a process that yields nothing passes (#57)
    @Test
    @Timeout(120)
    void thatAProcessThatLacksANameItYieldsFailsTheRun() throws Exception {
        String text = """
                specification test "yields" {
                  uses api 1, jq 1, xpath 1, regex 1
                  topic "get"

                  get list "https://source.test/events?position=1&pageSize=1&json" {
                    process "io.descoped.dc.core.TestProcessors$ReturnNextPagePosition"%s
                    call next()
                  }

                  get next "https://source.test/next" {
                  }
                }
                """;
        try (EngineCase engineCase = EngineCase.of(testServer)) {
            engineCase.source().script(request -> feed(request, 25));
            engineCase.settings().processor(ReturnNextPagePosition.class);

            Ending missing = engineCase.run(text.formatted(" yields missing"));
            assertEquals(WorkerStatus.FAILED, missing.status());
            assertEquals("IllegalStateException", outermost(missing), missing.causes()::toString);
            assertEquals(WorkerStatus.FAILED, engineCase.run(text.formatted(" yields nextPosition, missing")).status());
            assertEquals(WorkerStatus.COMPLETED, engineCase.run(text.formatted("")).status());
            assertEquals(List.of(LIST, LIST, LIST, "GET /next"), engineCase.source().lines());
        }
    }

    // each entry calls the function that fetches its event document; the entries are published in the order of the
    // page, each with its entry (serialized again) and its document (as it came), and every request has the worker's header
    @Test
    @Timeout(120)
    void thatEachEntryIsPublishedInPageOrderWithItsEventDocument() throws Exception {
        try (EngineCase engineCase = EngineCase.of(testServer)) {
            engineCase.source().script(request -> feed(request, 25));
            engineCase.settings().header(ACCEPT, XML).parameter(FROM_POSITION, 1);
            Ending ending = engineCase.run("""
                    specification test "getPage" {
                      uses api 1, xpath 1
                      topic "get"
                      parameter fromPosition = 0

                      get page "https://source.test/events?position=${fromPosition}&pageSize=10" {
                        items xpath '/feed/entry' key xpath '/entry/id' {
                          store entry
                          call event-doc(eventId = xpath '/entry/event-id')
                        }
                      }

                      get event-doc(eventId) "https://source.test/events/${eventId}?type=event" {
                        store event-doc
                      }
                    }
                    """);

            assertEquals(WorkerStatus.COMPLETED, ending.status());
            List<Message> messages = engineCase.messages(TOPIC);
            assertEquals(range(1, 10), messages.stream().map(Message::position).toList());
            for (Message message : messages) {
                int id = Integer.parseInt(message.position());
                assertEquals(XML_DECLARATION + "<entry><id>" + id + "</id><event-id>" + (id + 1000) + "</event-id></entry>", message.text(ENTRY));
                assertEquals("<event><event-id>" + (id + 1000) + "</event-id></event>", message.text(EVENT_DOC));
            }
            List<String> lines = engineCase.source().lines();
            assertEquals("GET /events?position=1&pageSize=10", lines.getFirst());
            // the entries' threads ask for the documents in no fixed order
            assertEquals(IntStream.rangeClosed(1001, 1010).mapToObj(id -> "GET /events/" + id + "?type=event")
                    .collect(Collectors.toCollection(TreeSet::new)), new TreeSet<>(lines.subList(1, lines.size())));
            assertEquals(11, lines.size());
            assertTrue(engineCase.source().requests().stream().allMatch(request -> XML.equals(request.header("accept"))));
        }
    }

    // a feed of an empty source, from the worker's nextPosition: the page has no entry, so its next is not read and the
    // feed ends after it: nothing is published, no page kept
    static final String EMPTY_FEED = """
            specification test "getPage" {
              uses api 1, xpath 1, regex 1
              topic "get"
              parameter nextPosition = 0

              feed loop "https://source.test/events?position=${fromPosition}&pageSize=0" {
                start fromPosition = "${nextPosition}"
                items xpath '/feed/entry' key xpath '/entry/id' {
                  store entry
                }
                next fromPosition = xpath '/feed/link[@rel="next"]/@href' | regex '(?<=[?&]position=)[^&]*'
              }
            }
            """;

    @Test
    @Timeout(120)
    void thatAnEmptyFeedEndsAfterItsFirstPage() throws Exception {
        try (EngineCase engineCase = EngineCase.of(testServer)) {
            engineCase.source().script(request -> feed(request, 25));
            engineCase.settings().header(ACCEPT, XML).parameter(NEXT_POSITION, 1);

            assertEquals(WorkerStatus.COMPLETED, engineCase.run(EMPTY_FEED).status());
            assertEquals(List.of("GET /events?position=1&pageSize=0"), engineCase.source().lines());
            assertEquals(List.of(), engineCase.positions(TOPIC));
            assertEquals(List.of(), engineCase.pages(TOPIC));
        }
    }

    // a request timeout of zero: no answer is waited for, so each attempt fails and the run fails; in a feed the
    // failure comes wrapped in a CompletionException
    @Test
    @Timeout(120)
    void thatARequestTimeoutOfZeroFailsTheRun() throws Exception {
        try (EngineCase engineCase = EngineCase.of(testServer)) {
            engineCase.source().script(request -> feed(request, 25));
            engineCase.settings().header(ACCEPT, XML).parameter(NEXT_POSITION, 1)
                    .configure("data.collector.http.request.timeout.seconds", "0");

            Ending ending = engineCase.run(EMPTY_FEED);

            assertEquals(WorkerStatus.FAILED, ending.status());
            assertEquals("CompletionException", outermost(ending), ending.causes()::toString);
            assertTrue(ending.causes().stream().anyMatch(cause -> cause.startsWith("TimeoutException")), ending.causes()::toString);
            // an attempt that timed out may or may not have reached the source before the run ended; at most three did
            assertTrue(engineCase.source().lines().size() <= 3, engineCase.source().lines()::toString);
            assertTrue(engineCase.source().lines().stream().allMatch("GET /events?position=1&pageSize=0"::equals));
            assertEquals(List.of(), engineCase.positions(TOPIC));
        }
    }

    // the event document answers 404 with a body that names an allowed error: it is accepted and stored as it came
    @Test
    @Timeout(120)
    void thatA404WhoseBodyNamesAnAllowedErrorIsAcceptedAndStored() throws Exception {
        try (EngineCase engineCase = EngineCase.of(testServer)) {
            engineCase.source().script(request -> request.path().startsWith(EVENTS + "/")
                    ? new Answer(404, XML, NOT_FOUND.getBytes(StandardCharsets.UTF_8), Duration.ZERO)
                    : feed(request, 25));
            engineCase.settings().header(ACCEPT, XML).parameter(FROM_POSITION, 1);
            Ending ending = engineCase.run("""
                    specification test "getPage" {
                      uses api 1, xpath 1
                      topic "get"
                      parameter fromPosition = 0

                      get page "https://source.test/events?position=${fromPosition}&pageSize=10" {
                        items xpath '/feed/entry' key xpath '/entry/id' {
                          store entry
                          call event-doc(eventId = xpath '/entry/event-id')
                        }
                      }

                      get event-doc(eventId) "https://source.test/events/${eventId}?type=event&404withResponseError" {
                        accept 200
                        accept 404 when xpath '/feil/kode' is "SM-002"
                        store event-doc-error
                      }
                    }
                    """);

            assertEquals(WorkerStatus.COMPLETED, ending.status());
            List<Message> messages = engineCase.messages(TOPIC);
            assertEquals(range(1, 10), messages.stream().map(Message::position).toList());
            assertTrue(messages.stream().allMatch(message -> NOT_FOUND.equals(message.text("event-doc-error"))));
            assertEquals(11, engineCase.source().lines().size(), "each document once: a 404 accepted is not tried again");
        }
    }

    // as the FREG bulk download waits for its batch: the page answers 404 twice, then the feed
    @Test
    @Timeout(120)
    void thatARetryWhileWaitsUntilThePageIsThere() throws Exception {
        try (EngineCase engineCase = EngineCase.of(testServer)) {
            engineCase.source().script(request -> request.repeat() < 2 ? Answer.text(404, "") : feed(request, 25));
            engineCase.settings().header(ACCEPT, XML).parameter(FROM_POSITION, 1);
            Ending ending = engineCase.run("""
                    specification test "getPage" {
                      uses api 1, xpath 1
                      topic "get"
                      parameter fromPosition = 0

                      get page "https://source.test/events?position=${fromPosition}&pageSize=10&retries=2" {
                        retry while 404 every 100ms
                        accept 200
                        items xpath '/feed/entry' key xpath '/entry/id' {
                          store entry
                        }
                      }
                    }
                    """);

            assertEquals(WorkerStatus.COMPLETED, ending.status());
            String page = "GET /events?position=1&pageSize=10&retries=2";
            assertEquals(List.of(page, page, page), engineCase.source().lines());
            assertEquals(range(1, 10), engineCase.positions(TOPIC));
        }
    }

    // a run the entry limit cuts, then a run without it. No page of the feed is complete, so the second run starts the
    // feed again from its start: the cut page is fetched again, and its entries written are not written again
    @Test
    @Timeout(120)
    void thatARunCutByItsEntryLimitIsResumedAndWritesEachEntryOnce() throws Exception {
        try (EngineCase engineCase = EngineCase.of(testServer)) {
            engineCase.source().script(request -> feed(request, 25));
            engineCase.settings().readAhead(5).stopAtNumberOfIterations(5);

            assertEquals(WorkerStatus.COMPLETED, engineCase.run(PAGES_SPECIFICATION.formatted(10)).status());
            assertEquals(range(1, 5), engineCase.positions(TOPIC));
            assertEquals(List.of(), engineCase.pages(TOPIC), "the cut page is not kept");

            engineCase.settings().stopAtNumberOfIterations(null);
            assertEquals(WorkerStatus.COMPLETED, engineCase.run(PAGES_SPECIFICATION.formatted(10)).status());
            assertEquals(range(1, 30), engineCase.positions(TOPIC));
            assertEquals(List.of("1", "11", "21"), engineCase.pages(TOPIC));
            List<Message> messages = engineCase.messages(TOPIC);
            assertTrue(messages.stream().allMatch(message -> message.text(EVENT_DOC) != null), "each entry has its document");
        }
    }

    // the entries of a page fan out five at a time (the queue buffer threshold); the entry limit of 100 counts the
    // pages of 20 too, so the run ends before its hundredth entry
    @Test
    @Timeout(120)
    void thatAFeedWhoseEntriesFanOutInBatchesWritesEachEntryOnce() throws Exception {
        try (EngineCase engineCase = EngineCase.of(testServer)) {
            engineCase.source().script(request -> feed(request, 101));
            engineCase.settings().configure("data.collector.parallel.queueBuffer.threshold", "5").readAhead(15)
                    .stopAtNumberOfIterations(100);

            assertEquals(WorkerStatus.COMPLETED, engineCase.run(PAGES_SPECIFICATION.formatted(20)).status());
            assertEquals(range(1, 96), engineCase.positions(TOPIC));
            assertEquals(List.of("1", "21", "41", "61"), engineCase.pages(TOPIC));
        }
    }
}
