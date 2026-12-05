package io.descoped.dc.core;

import io.descoped.dc.api.Processor;
import io.descoped.dc.api.context.ExecutionContext;
import io.descoped.dc.api.http.Response;
import io.descoped.dc.core.EngineCase.Status;
import io.descoped.dc.test.server.TestServer;
import io.descoped.dc.test.server.TestServerExtension;
import io.descoped.dc.test.simulator.ScriptedSource.Answer;
import io.descoped.dc.test.simulator.ScriptedSource.Received;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.extension.ExtendWith;

import javax.inject.Inject;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;

/*
 * Pins of the kinds of request and step no golden run uses, on the engine as it is: a PUT, a DELETE, a POST with a
 * form body and with a multipart body, and a process step. Each test is the text of a specification (EngineCase)
 * against the scripted source, which answers each request with {"method": ..., "target": ...}, and looks at what
 * the source got (the method, the target, the Content-Type, the header x-pin and the body) and at what a step after
 * the request read of its answer. A console step is used by the golden runs (enhetsregisteret-updates and
 * ske-freg-brsv-bulk-uttrekk, in BrregGoldenRunTest and FregGoldenRunTest): a step after it reads the response as
 * before it, which those runs show.
 *
 * The processor of the process step implements both methods of Processor, which do the same: the one that takes and
 * gives an ExecutionContext, which today's engine calls, and the one on plain values, which the engine that runs the
 * model calls. That is the interface a caller writes a processor to, so this test names it.
 */
@ExtendWith(TestServerExtension.class)
class EngineNodeKindPinsTest {

    static final String CONTENT_TYPE = "Content-Type";
    static final Pattern BOUNDARY = Pattern.compile("boundary=([^;\\s]+)");
    static final String FROM_PROCESSOR = "fromProcessor";
    static final String PROCESSED = "processed";

    @Inject
    TestServer testServer;

    @BeforeEach
    void reset() {
        Recorder.SEEN.clear();
    }

    // every request is answered with its method and target
    EngineCase captureCase() {
        EngineCase engineCase = EngineCase.of(testServer);
        engineCase.source().script(request -> Answer.json("""
                {"method": "%s", "target": "%s"}""".formatted(request.method(), request.target())));
        return engineCase;
    }

    // a request as one line: the method, the target, the Content-Type and x-pin headers and the body, with a
    // multipart boundary, which is random, written as BOUNDARY and the line ends of the body as \r and \n
    static String captured(Received request) {
        String contentType = request.header(CONTENT_TYPE);
        String body = request.bodyText();
        if (contentType != null) {
            Matcher boundary = BOUNDARY.matcher(contentType);
            if (boundary.find()) {
                body = body.replace(boundary.group(1), "BOUNDARY");
                contentType = contentType.replace(boundary.group(1), "BOUNDARY");
            }
        }
        return request.method() + " " + request.target()
                + " | content-type: " + contentType
                + " | x-pin: " + request.header("x-pin")
                + " | body: " + body.replace("\r", "\\r").replace("\n", "\\n");
    }

    static List<String> captured(EngineCase engineCase) {
        return engineCase.source().requests().stream().map(EngineNodeKindPinsTest::captured).toList();
    }

    // a PUT sends its plain text body, filled in, with no Content-Type; a DELETE sends no body. The step after each
    // reads the answer to it: the DELETE's URL holds the PUT's method, and the last GET's the DELETE's
    @Test
    @Timeout(120)
    void thatAPutSendsItsBodyAndADeleteNoneAndTheStepAfterEachReadsItsAnswer() throws Exception {
        try (EngineCase engineCase = captureCase()) {
            assertEquals(Status.COMPLETED, engineCase.run("""
                    specification KINDS "put and delete" {
                      topic "kinds"
                      var name = "first"

                      put put "https://source.test/items/1001" {
                        header x-pin = "put ${name}"
                        body text "{\\"name\\": \\"${name}\\"}"
                        call delete(method = jq '.method')
                      }

                      delete delete "https://source.test/items/1001?after=${method}" {
                        header x-pin = "delete"
                        call after(method = jq '.method')
                      }

                      get after "https://source.test/after?method=${method}" {
                      }
                    }
                    """).status());

            assertEquals(List.of(
                    "PUT /items/1001 | content-type: null | x-pin: put first | body: {\"name\": \"first\"}",
                    "DELETE /items/1001?after=PUT | content-type: null | x-pin: delete | body: ",
                    "GET /after?method=DELETE | content-type: null | x-pin: null | body: "), captured(engineCase));
        }
    }

    // a form body is sent as it is written, filled in, with its Content-Type; the value filled in is not encoded, so a
    // space (or an & or =) in a variable is sent raw and breaks the form (X6). A multipart body sends its parts as
    // written: a part's value is not filled in, and a file part has no Content-Type (X7)
    @Test
    @Tag("odd")
    @Timeout(120)
    void thatAFormBodyIsFilledInAndAMultipartBodyIsSentAsWritten() throws Exception {
        try (EngineCase engineCase = captureCase()) {
            assertEquals(Status.COMPLETED, engineCase.run("""
                    specification KINDS "form and multipart" {
                      topic "kinds"
                      var name = "first second"

                      post form "https://source.test/form" {
                        body form "a=1&name=${name}"
                        call parts()
                      }

                      post parts "https://source.test/parts" {
                        part text = "${name}"
                        part file file "file.txt" = "file content"
                      }
                    }
                    """).status());

            assertEquals(List.of(
                    "POST /form | content-type: application/x-www-form-urlencoded | x-pin: null | body: a=1&name=first second",
                    "POST /parts | content-type: multipart/form-data;boundary=BOUNDARY | x-pin: null | body: "
                            + "--BOUNDARY\\r\\nContent-Disposition: form-data; name=\"text\"\\r\\n\\r\\n${name}\\r\\n"
                            + "--BOUNDARY\\r\\nContent-Disposition: form-data; name=\"file\"; filename=\"file.txt\"\\r\\n\\r\\nfile content\\r\\n"
                            + "--BOUNDARY--\\r\\n"),
                    captured(engineCase));
        }
    }

    // the processor is given the response of the request it is a step of and the variables of the run; what it returns
    // is seen by the steps after it, which still read the response
    @Test
    @Timeout(120)
    void thatAProcessIsGivenTheResponseAndItsOutputReachesTheStepsAfterIt() throws Exception {
        try (EngineCase engineCase = captureCase()) {
            engineCase.settings().processor(Recorder.class);
            assertEquals(Status.COMPLETED, engineCase.run("""
                    specification KINDS "process" {
                      topic "kinds"
                      var name = "first"

                      get start "https://source.test/start" {
                        process "io.descoped.dc.core.EngineNodeKindPinsTest$Recorder" yields fromProcessor
                        call after(method = jq '.method')
                      }

                      get after "https://source.test/after?seen=${fromProcessor}&method=${method}" {
                      }
                    }
                    """).status());

            assertEquals(List.of(
                    "body {\"method\": \"GET\", \"target\": \"/start\"}",
                    "variables [name]"), Recorder.seen());
            assertEquals(List.of(
                    "GET /start | content-type: null | x-pin: null | body: ",
                    "GET /after?seen=processed&method=GET | content-type: null | x-pin: null | body: "), captured(engineCase));
        }
    }

    // H3a: a called function gives back what its process step sets, as it gives back its next values: the call after
    // it sees fromProcessor. On the engine that runs the model (H3a in docs/new-engine.md), a call gives nothing back
    @Test
    @Timeout(120)
    void thatACalledFunctionGivesBackWhatItsProcessSets() throws Exception {
        try (EngineCase engineCase = captureCase()) {
            engineCase.settings().processor(Recorder.class);
            assertEquals(Status.COMPLETED, engineCase.run("""
                    specification KINDS "process given back" {
                      topic "kinds"
                      var fromProcessor = "unset"

                      get start "https://source.test/start" {
                        call middle()
                        call after()
                      }

                      get middle "https://source.test/middle" {
                        process "io.descoped.dc.core.EngineNodeKindPinsTest$Recorder" yields fromProcessor
                      }

                      get after "https://source.test/after?seen=${fromProcessor}" {
                      }
                    }
                    """).status());

            assertEquals(List.of("GET /start", "GET /middle",
                            "GET /after?seen=" + (EngineCase.onTheModelEngine() ? "unset" : PROCESSED)),
                    engineCase.source().lines());
        }
    }

    /**
     * Writes down the body of the response it is given and the names of the variables it sees, and returns the
     * variable {@code fromProcessor}.
     */
    public static class Recorder implements Processor {

        static final List<String> SEEN = new CopyOnWriteArrayList<>();

        // what the processor was given, in the order it was called
        static List<String> seen() {
            return List.copyOf(SEEN);
        }

        @Override
        public ExecutionContext process(ExecutionContext input) {
            seen(input.state(Response.class), input.variables());
            return ExecutionContext.empty().variable(FROM_PROCESSOR, PROCESSED);
        }

        @Override
        public Map<String, Object> process(Input input) {
            seen(input.response(), input.variables());
            return Map.of(FROM_PROCESSOR, PROCESSED);
        }

        static void seen(Response response, Map<String, Object> variables) {
            SEEN.add("body " + (response == null ? null : new String(response.body(), StandardCharsets.UTF_8)));
            SEEN.add("variables " + new TreeSet<>(variables.keySet()));
        }
    }
}
