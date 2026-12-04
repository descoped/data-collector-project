package io.descoped.dc.core;

import io.descoped.dc.api.Processor;
import io.descoped.dc.api.Specification;
import io.descoped.dc.api.context.ExecutionContext;
import io.descoped.dc.api.http.Response;
import io.descoped.dc.api.node.builder.SpecificationBuilder;
import io.descoped.dc.core.controller.CaptureController;
import io.descoped.dc.core.executor.Worker;
import io.descoped.dc.test.server.TestServer;
import io.descoped.dc.test.server.TestServerExtension;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.extension.ExtendWith;

import javax.inject.Inject;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import java.util.concurrent.CopyOnWriteArrayList;

import static io.descoped.dc.api.Builders.bodyPublisher;
import static io.descoped.dc.api.Builders.context;
import static io.descoped.dc.api.Builders.delete;
import static io.descoped.dc.api.Builders.execute;
import static io.descoped.dc.api.Builders.get;
import static io.descoped.dc.api.Builders.jqpath;
import static io.descoped.dc.api.Builders.post;
import static io.descoped.dc.api.Builders.process;
import static io.descoped.dc.api.Builders.put;
import static io.descoped.dc.api.Builders.status;
import static org.junit.jupiter.api.Assertions.assertEquals;

/*
 * Pins of the node kinds no golden run uses, on the engine as it is: a PUT, a DELETE, a POST with a form body and with
 * a multipart body, and a Process step. Each test drives a whole run against a source that writes down every request
 * it receives (CaptureController: method, target, Content-Type, the header x-pin and the body), and looks only at those
 * requests: what was sent, and what a step after the request read of its answer. A Console step is used by the golden
 * runs (enhetsregisteret-updates and ske-freg-brsv-bulk-uttrekk, in BrregGoldenRunTest and FregGoldenRunTest): a step
 * after it reads the response as before it, which those runs show.
 */
@ExtendWith(TestServerExtension.class)
class EngineNodeKindPinsTest {

    static final String METHOD = "method";
    static final String METHOD_QUERY = ".method";
    static final String AFTER = "after";
    static final String SPECIFICATION = "KINDS";
    static final String TOPIC = "kinds";
    static final String DELETE = "delete";

    @Inject
    TestServer testServer;

    @BeforeEach
    void reset() {
        CaptureController.reset();
        Recorder.SEEN.clear();
    }

    String url(String target) {
        return testServer.testURL(CaptureController.CONTEXT_PATH + target);
    }

    // the source needs the test server's authorization, given to the worker as a header (the specification has none)
    void run(SpecificationBuilder specification) {
        Worker.newBuilder()
                .specification(specification)
                .configuration(Map.of("content.stream.connector", "discarding"))
                .header("Authorization", testServer.authorization().orElseThrow())
                .processor(Recorder.class)
                .build()
                .run();
    }

    // a PUT sends its plain text body, filled in, with no Content-Type; a DELETE sends no body. The step after each
    // reads the answer to it: the DELETE's URL holds the PUT's method, and the last GET's the DELETE's
    @Test
    @Timeout(60)
    void thatAPutSendsItsBodyAndADeleteNoneAndTheStepAfterEachReadsItsAnswer() {
        run(Specification.start(SPECIFICATION, "put and delete", "put")
                .configure(context().topic(TOPIC).variable("name", "first"))
                .function(put("put")
                        .url(url("/items/1001"))
                        .header("x-pin", "put ${name}")
                        .data(bodyPublisher().plainText("{\"name\": \"${name}\"}"))
                        .validate(status().success(200))
                        .pipe(execute(DELETE).inputVariable(METHOD, jqpath(METHOD_QUERY))))
                .function(delete(DELETE)
                        .url(url("/items/1001?after=${method}"))
                        .header("x-pin", "delete")
                        .validate(status().success(200))
                        .pipe(execute(AFTER).inputVariable(METHOD, jqpath(METHOD_QUERY))))
                .function(get(AFTER)
                        .url(url("/after?method=${method}"))
                        .validate(status().success(200))));

        assertEquals(List.of(
                "PUT /items/1001 | content-type: null | x-pin: put first | body: {\"name\": \"first\"}",
                "DELETE /items/1001?after=PUT | content-type: null | x-pin: delete | body: ",
                "GET /after?method=DELETE | content-type: null | x-pin: null | body: "), CaptureController.requests());
    }

    // a form body is sent as it is written, filled in, with its Content-Type; the value filled in is not encoded, so a
    // space (or an & or =) in a variable is sent raw and breaks the form, which I believe is a defect. A multipart body
    // sends its parts as written: a part's value is not filled in, and a file part has no Content-Type
    @Test
    @Timeout(60)
    void thatAFormBodyIsFilledInAndAMultipartBodyIsSentAsWritten() {
        run(Specification.start(SPECIFICATION, "form and multipart", "form")
                .configure(context().topic(TOPIC).variable("name", "first second"))
                .function(post("form")
                        .url(url("/form"))
                        .data(bodyPublisher().urlEncoded("a=1&name=${name}"))
                        .validate(status().success(200))
                        .pipe(execute("parts")))
                .function(post("parts")
                        .url(url("/parts"))
                        .data(bodyPublisher()
                                .textPart("text", "${name}")
                                .formPart("file", "file.txt", "file content"))
                        .validate(status().success(200))));

        assertEquals(List.of(
                "POST /form | content-type: application/x-www-form-urlencoded | x-pin: null | body: a=1&name=first second",
                "POST /parts | content-type: multipart/form-data;boundary=BOUNDARY | x-pin: null | body: "
                        + "--BOUNDARY\\r\\nContent-Disposition: form-data; name=\"text\"\\r\\n\\r\\n${name}\\r\\n"
                        + "--BOUNDARY\\r\\nContent-Disposition: form-data; name=\"file\"; filename=\"file.txt\"\\r\\n\\r\\nfile content\\r\\n"
                        + "--BOUNDARY--\\r\\n"),
                CaptureController.requests());
    }

    // the processor is given the response of the request it is a step of and the variables of the run; what it returns
    // is seen by the steps after it, which still read the response
    @Test
    @Timeout(60)
    void thatAProcessIsGivenTheResponseAndItsOutputReachesTheStepsAfterIt() {
        run(Specification.start(SPECIFICATION, "process", "start")
                .configure(context().topic(TOPIC).variable("name", "first"))
                .function(get("start")
                        .url(url("/start"))
                        .validate(status().success(200))
                        .pipe(process(Recorder.class).output("fromProcessor"))
                        .pipe(execute(AFTER).inputVariable(METHOD, jqpath(METHOD_QUERY))))
                .function(get(AFTER)
                        .url(url("/after?seen=${fromProcessor}&method=${method}"))
                        .validate(status().success(200))));

        assertEquals(List.of(
                "body {\"method\": \"GET\", \"target\": \"/start\"}",
                "variables [name]"), Recorder.seen());
        assertEquals(List.of(
                "GET /start | content-type: null | x-pin: null | body: ",
                "GET /after?seen=processed&method=GET | content-type: null | x-pin: null | body: "), CaptureController.requests());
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
            Response response = input.state(Response.class);
            SEEN.add("body " + (response == null ? null : new String(response.body(), StandardCharsets.UTF_8)));
            SEEN.add("variables " + new TreeSet<>(input.variables().keySet()));
            return ExecutionContext.empty().variable("fromProcessor", "processed");
        }
    }
}
