package io.descoped.dc.core;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import io.descoped.dc.api.Processor;
import io.descoped.dc.api.context.ExecutionContext;
import io.descoped.dc.api.http.BodyHandler;
import io.descoped.dc.api.http.Headers;
import io.descoped.dc.api.http.Response;
import io.descoped.dc.api.plan.PlanStep;
import io.descoped.dc.api.util.JsonParser;
import io.descoped.dc.core.EngineCase.Ending;
import io.descoped.dc.core.EngineCase.Message;
import io.descoped.dc.core.EngineCase.Status;
import io.descoped.dc.core.executor.Executor;
import io.descoped.dc.core.executor.ProcessorRegistry;
import io.descoped.dc.core.handler.Queries;
import io.descoped.dc.core.metrics.MetricSamples;
import io.descoped.dc.test.plan.PlanSteps;
import io.descoped.dc.test.server.TestServer;
import io.descoped.dc.test.server.TestServerExtension;
import io.descoped.dc.test.simulator.ScriptedSource.Answer;
import io.descoped.dc.test.simulator.ScriptedSource.Received;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.extension.ExtendWith;

import javax.inject.Inject;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import static io.descoped.dc.api.Builders.process;
import static io.descoped.dc.api.Builders.xpath;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/*
 * Runs of a GET: a process step, a page of entries each with its own document, an empty feed, a request timeout of
 * zero, a 404 accepted by its body, retry while, a paginate cut by its entry limit and resumed, and a paginate whose
 * entries fan out in batches. Each run is the text of a specification (EngineCase) against a feed the test scripts
 * (feed below), as the test server's mock feed answers. The unit tests at the end run a process step and the XPath
 * query on today's classes: they go with today's engine.
 */
@ExtendWith(TestServerExtension.class)
class GetTest {

    static final String TOPIC = "get";
    static final String PAGES = TOPIC + "-pages";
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

    // a paginate over the feed from the last position the topic holds, read ahead 5, its pages kept, each entry
    // stored with its event document. The blanks: the entry limit, the page size and the configuration of the feed
    static final String PAGES_SPECIFICATION = """
            specification test "getPage" {
              topic "get"
              %s
              header accept = "application/xml"

              var nextPosition = ${contentStream.lastOrInitialPosition(1)}

              paginate page-loop {
                cursor fromPosition = nextPosition
                until nextPosition is null
                read-ahead %s
                keep-pages
                call page()
              }

              get page "https://source.test/events?position=${fromPosition}&pageSize=%s" {
                accept 200..299
                console
                items xpath '/feed/entry' key xpath '/entry/id' {
                  store entry
                  call event-doc(eventId = xpath '/entry/event-id')
                }
                next nextPosition = xpath '/feed/link[@rel="next"]/@href' | regex '(?<=[?&]position=)[^&]*'
              }

              get event-doc "https://source.test/events/${eventId}?type=event" {
                store event-doc
              }
            }
            """;

    final String xml =
            "<?xml version=\"1.0\"?>" +
                    "<feed>" +
                    "    <entry>" +
                    "        <id>1</id>" +
                    "    </entry>" +
                    "    <entry>" +
                    "        <id>2</id>" +
                    "    </entry>" +
                    "    <entry>" +
                    "        <id>3</id>" +
                    "    </entry>" +
                    "</feed>";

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

    // the processor's output, the position after the last entry of the list, is seen by the call after it
    @Test
    @Timeout(120)
    void thatAProcessorsOutputReachesTheStepAfterIt() throws Exception {
        try (EngineCase engineCase = EngineCase.of(testServer)) {
            engineCase.source().script(request -> feed(request, 25));
            engineCase.settings().processor(ReturnNextPagePosition.class).variable(FROM_POSITION, 1);
            Ending ending = engineCase.run("""
                    specification test "getList" {
                      topic "get"

                      get list "https://source.test/events?position=${fromPosition}&pageSize=10&json" {
                        process "io.descoped.dc.core.GetTest$ReturnNextPagePosition" yields nextPosition
                        call next()
                      }

                      get next "https://source.test/next?position=${nextPosition}" {
                      }
                    }
                    """);

            assertEquals(Status.COMPLETED, ending.status());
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
                  topic "get"

                  get list "https://source.test/events?position=1&pageSize=1&json" {
                    process "io.descoped.dc.core.GetTest$ReturnNextPagePosition"%s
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
            assertEquals(Status.FAILED, missing.status());
            assertEquals("IllegalStateException", outermost(missing), missing.causes()::toString);
            assertEquals(Status.FAILED, engineCase.run(text.formatted(" yields nextPosition, missing")).status());
            assertEquals(Status.COMPLETED, engineCase.run(text.formatted("")).status());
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
            engineCase.settings().header(ACCEPT, XML).variable(FROM_POSITION, 1);
            Ending ending = engineCase.run("""
                    specification test "getPage" {
                      topic "get"

                      get page "https://source.test/events?position=${fromPosition}&pageSize=10" {
                        items xpath '/feed/entry' key xpath '/entry/id' {
                          store entry
                          call event-doc(eventId = xpath '/entry/event-id')
                        }
                      }

                      get event-doc "https://source.test/events/${eventId}?type=event" {
                        store event-doc
                      }
                    }
                    """);

            assertEquals(Status.COMPLETED, ending.status());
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

    // the paginate of an empty feed: its cursor's variable is not set, so the worker's fromPosition is the cursor; the
    // page has no entry, so its next is not read and the paginate ends after it: nothing is published, no page kept
    static final String EMPTY_FEED = """
            specification test "getPage" {
              topic "get"

              paginate loop {
                cursor fromPosition = nextPosition
                until nextPosition is null
                read-ahead 150
                keep-pages
                call feed()
              }

              get feed "https://source.test/events?position=${fromPosition}&pageSize=0" {
                items xpath '/feed/entry' key xpath '/entry/id' {
                  store entry
                }
              }
            }
            """;

    @Test
    @Timeout(120)
    void thatAnEmptyFeedEndsThePaginateAfterItsFirstPage() throws Exception {
        try (EngineCase engineCase = EngineCase.of(testServer)) {
            engineCase.source().script(request -> feed(request, 25));
            engineCase.settings().header(ACCEPT, XML).variable(FROM_POSITION, 1);

            assertEquals(Status.COMPLETED, engineCase.run(EMPTY_FEED).status());
            assertEquals(List.of("GET /events?position=1&pageSize=0"), engineCase.source().lines());
            assertEquals(List.of(), engineCase.positions(TOPIC));
            assertEquals(List.of(), engineCase.positions(PAGES));
        }
    }

    // a request timeout of zero: no answer is waited for, so each attempt fails and the run fails; under a paginate
    // the failure comes wrapped in a CompletionException
    @Test
    @Timeout(120)
    void thatARequestTimeoutOfZeroFailsTheRun() throws Exception {
        try (EngineCase engineCase = EngineCase.of(testServer)) {
            engineCase.source().script(request -> feed(request, 25));
            engineCase.settings().header(ACCEPT, XML).variable(FROM_POSITION, 1)
                    .configure("data.collector.http.request.timeout.seconds", "0");

            Ending ending = engineCase.run(EMPTY_FEED);

            assertEquals(Status.FAILED, ending.status());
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
            engineCase.settings().header(ACCEPT, XML).variable(FROM_POSITION, 1);
            Ending ending = engineCase.run("""
                    specification test "getPage" {
                      topic "get"

                      get page "https://source.test/events?position=${fromPosition}&pageSize=10" {
                        items xpath '/feed/entry' key xpath '/entry/id' {
                          store entry
                          call event-doc(eventId = xpath '/entry/event-id')
                        }
                      }

                      get event-doc "https://source.test/events/${eventId}?type=event&404withResponseError" {
                        accept 200
                        accept 404 when xpath '/feil/kode' is "SM-002"
                        store event-doc-error
                      }
                    }
                    """);

            assertEquals(Status.COMPLETED, ending.status());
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
            engineCase.settings().header(ACCEPT, XML).variable(FROM_POSITION, 1);
            Ending ending = engineCase.run("""
                    specification test "getPage" {
                      topic "get"

                      get page "https://source.test/events?position=${fromPosition}&pageSize=10&retries=2" {
                        retry while 404 every 100ms
                        accept 200
                        items xpath '/feed/entry' key xpath '/entry/id' {
                          store entry
                        }
                      }
                    }
                    """);

            assertEquals(Status.COMPLETED, ending.status());
            String page = "GET /events?position=1&pageSize=10&retries=2";
            assertEquals(List.of(page, page, page), engineCase.source().lines());
            assertEquals(range(1, 10), engineCase.positions(TOPIC));
        }
    }

    // a run the entry limit cuts, then a run without it. The resume mark is the topic's last position, and the
    // second run asks from that position: the entries up to it on that page are fetched again and not written again
    @Test
    @Timeout(120)
    void thatARunCutByItsEntryLimitIsResumedAndWritesEachEntryOnce() throws Exception {
        try (EngineCase engineCase = EngineCase.of(testServer)) {
            engineCase.source().script(request -> feed(request, 25));

            assertEquals(Status.COMPLETED, engineCase.run(PAGES_SPECIFICATION.formatted("limit 5 entries", 5, 10)).status());
            assertEquals(range(1, 5), engineCase.positions(TOPIC));
            assertEquals(List.of(), engineCase.positions(PAGES), "the cut page is not kept");

            assertEquals(Status.COMPLETED, engineCase.run(PAGES_SPECIFICATION.formatted("", 5, 10)).status());
            assertEquals(range(1, 24), engineCase.positions(TOPIC));
            assertEquals(List.of("5", "15"), engineCase.positions(PAGES));
            List<Message> messages = engineCase.messages(TOPIC);
            assertTrue(messages.stream().allMatch(message -> message.text(EVENT_DOC) != null), "each entry has its document");
        }
    }

    // the entries of a page fan out five at a time (the queue buffer threshold); the entry limit of 100 counts the
    // pages of 20 too, so the run ends before its hundredth entry
    @Test
    @Timeout(120)
    void thatAPaginateWhoseEntriesFanOutInBatchesWritesEachEntryOnce() throws Exception {
        try (EngineCase engineCase = EngineCase.of(testServer)) {
            engineCase.source().script(request -> feed(request, 101));
            engineCase.settings().configure("data.collector.parallel.queueBuffer.threshold", "5");

            assertEquals(Status.COMPLETED, engineCase.run(PAGES_SPECIFICATION.formatted("limit 100 entries", 15, 20)).status());
            assertEquals(range(1, 96), engineCase.positions(TOPIC));
            assertEquals(List.of("1", "21", "41", "61"), engineCase.positions(PAGES));
        }
    }

    // the context of a run, with ReturnNextPagePosition registered as a worker registers it, and the response
    static ExecutionContext processInput(String body) {
        ExecutionContext input = ExecutionContext.empty().state(Response.class,
                new MockResponse("http://example.com", new Headers(), 200, body.getBytes()));
        input.services().register(ProcessorRegistry.class, ProcessorRegistry.resolve(
                Set.of(ReturnNextPagePosition.class.getName()), Set.of(ReturnNextPagePosition.class)));
        return input;
    }

    @Test
    void thatProcessorReturnsNextPagePosition() {
        ExecutionContext input = processInput("[{\"id\": \"1\"}, {\"id\": \"2\"}]");

        ExecutionContext output = Executor.execute(PlanSteps.of(process(ReturnNextPagePosition.class).output(NEXT_POSITION).build()), input);
        assertNotNull(output);

        assertEquals(3L, output.variables().get(NEXT_POSITION));
    }

    @Test
    void thatProcessorWithoutRequiredOutputFails() {
        ExecutionContext input = processInput("[{\"id\": \"1\"}]");
        PlanStep step = PlanSteps.of(process(ReturnNextPagePosition.class).output("missing").build());

        assertThrows(IllegalStateException.class, () -> Executor.execute(step, input));
    }

    // #57: every required output must be present, and a process without required outputs passes the check
    @Test
    void thatEveryRequiredOutputMustBePresent() {
        ExecutionContext input = processInput("[{\"id\": \"1\"}]");
        PlanStep oneOfTwo = PlanSteps.of(process(ReturnNextPagePosition.class).output(NEXT_POSITION).output("missing").build());
        PlanStep none = PlanSteps.of(process(ReturnNextPagePosition.class).build());

        assertThrows(IllegalStateException.class, () -> Executor.execute(oneOfTwo, input));
        assertNotNull(Executor.execute(none, input));
    }

    @Test
    void thatXpathReturnsList() {
        List<?> list = Queries.from(PlanSteps.of(xpath("/feed/entry").build())).evaluateList(xml.getBytes());

        assertEquals(3, list.size());
    }

    @Test
    void thatXpathReturnsItem() {
        List<?> list = Queries.from(PlanSteps.of(xpath("/feed/entry").build())).evaluateList(xml.getBytes());
        List<String> positionsList = list.stream().map(item -> Queries.from(PlanSteps.of(xpath("/entry/id").build())).evaluateStringLiteral(item)).toList();

        assertEquals(3, positionsList.size());
    }

    static class MockResponse implements Response {

        private final String url;
        private final Headers headers;
        private final int statusCode;
        private final byte[] payload;
        private final Response previousResponse;

        public MockResponse(String url, Headers headers, int statusCode, byte[] payload) {
            this.url = url;
            this.headers = headers;
            this.statusCode = statusCode;
            this.payload = payload;
            this.previousResponse = null;
        }

        @Override
        public String url() {
            return url;
        }

        @Override
        public Headers headers() {
            return headers;
        }

        @Override
        public int statusCode() {
            return statusCode;
        }

        @Override
        public byte[] body() {
            return payload;
        }

        @Override
        public <R> Optional<BodyHandler<R>> bodyHandler() {
            return Optional.empty();
        }

        @Override
        public Optional<Response> previousResponse() {
            return Optional.ofNullable(previousResponse);
        }
    }

    /**
     * Sets {@code nextPosition} to the id of the last entry of a JSON list, plus one.
     */
    public static class ReturnNextPagePosition implements Processor {

        @Override
        public ExecutionContext process(ExecutionContext input) {
            ExecutionContext output = ExecutionContext.empty();
            output.variables().put(NEXT_POSITION, nextPosition(input.state(Response.class)));
            return output;
        }

        @Override
        public Map<String, Object> process(Input input) {
            return Map.of(NEXT_POSITION, nextPosition(input.response()));
        }

        static long nextPosition(Response response) {
            String body = new String(response.body(), StandardCharsets.UTF_8);
            ArrayNode nodeList = JsonParser.createJsonParser().fromJson(body, ArrayNode.class);
            JsonNode lastNode = nodeList.get(nodeList.size() - 1);
            return lastNode.get("id").asLong() + 1L;
        }
    }

}
