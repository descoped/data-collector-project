package io.descoped.dc.core;

import io.descoped.dc.core.executor.WorkerStatus;
import io.descoped.dc.core.limits.HostLimiters;
import io.descoped.dc.test.server.TestServer;
import io.descoped.dc.test.server.TestServerExtension;
import io.descoped.dc.testkit.simulator.ScriptedSource.Answer;
import io.descoped.dc.testkit.simulator.ScriptedSource.Received;
import io.descoped.dc.testkit.Ending;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.extension.ExtendWith;

import javax.inject.Inject;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/*
 * Which statuses a request accepts (D15, F12, F13), as text (EngineCase), as a caller sees it. The scripted source answers /status?code=c&error=e with the status c and the body
 * <feil><kode>e</kode></feil>. An answer not accepted is a failed attempt: it is tried three times, then the run fails.
 */
@ExtendWith(TestServerExtension.class)
class StatusPinsTest {

    static final String HTTP_ERROR = "HttpErrorException: ";
    static final String NONE = "none";
    static final String RANGE = "accept 200..299";

    // one GET of /status; the blanks: its accept lines, the status and the error the source answers
    static final String STATUS = """
            specification STATUS "accepted statuses" {
              uses api 1, jq 1, xpath 1, regex 1
              topic "status"

              get status "https://source.test/status?code=%s&error=%s" {
                %s
              }
            }
            """;

    @Inject
    TestServer testServer;

    static Answer answer(Received request) {
        return new Answer(Integer.parseInt(request.query("code")), "application/xml",
                ("<feil><kode>" + request.query("error") + "</kode></feil>").getBytes(StandardCharsets.UTF_8), Duration.ZERO);
    }

    static EngineCase statusCase(TestServer testServer) {
        EngineCase engineCase = EngineCase.of(testServer);
        engineCase.source().script(StatusPinsTest::answer);
        return engineCase;
    }

    // how a run of one GET with the accept lines ends when the source answers the code with the error; the source
    // is asked once when the answer is accepted, three times when not. Each run starts on a host the limiter does not
    // know, so the retries of the runs before it do not spend its retry budget
    static Ending ending(EngineCase engineCase, String accepts, int code, String error) throws InterruptedException {
        HostLimiters.shared().clear();
        int before = engineCase.source().requests().size();
        Ending ending = engineCase.run(STATUS.formatted(code, error, accepts));
        int asked = engineCase.source().requests().size() - before;
        assertEquals(ending.status() == WorkerStatus.COMPLETED ? 1 : 3, asked, () -> code + " " + error + ": " + ending.causes());
        return ending;
    }

    static WorkerStatus status(EngineCase engineCase, String accepts, int code, String error) throws InterruptedException {
        return ending(engineCase, accepts, code, error).status();
    }

    // without an accept line only 200 passes (F12)
    @Test
    @Timeout(120)
    void thatWithoutAnAcceptOnly200IsAccepted() throws Exception {
        try (EngineCase engineCase = statusCase(testServer)) {
            assertEquals(WorkerStatus.COMPLETED, status(engineCase, "", 200, NONE));
            assertEquals(WorkerStatus.FAILED, status(engineCase, "", 201, NONE));
            assertEquals(WorkerStatus.FAILED, status(engineCase, "", 404, NONE));
        }
    }

    // a range accepts every code in it, any whole number: 206, 207 and 299, which has no name, are accepted, and 500 is
    // refused with its status in the message
    @Test
    @Timeout(120)
    void thatARangeAcceptsEveryCodeInIt() throws Exception {
        try (EngineCase engineCase = statusCase(testServer)) {
            assertEquals(WorkerStatus.COMPLETED, status(engineCase, RANGE, 200, NONE));
            assertEquals(WorkerStatus.COMPLETED, status(engineCase, RANGE, 206, NONE));
            assertEquals(WorkerStatus.COMPLETED, status(engineCase, RANGE, 207, NONE));
            assertEquals(WorkerStatus.COMPLETED, status(engineCase, RANGE, 299, NONE));
            Ending serverError = ending(engineCase, RANGE, 500, NONE);
            assertEquals(WorkerStatus.FAILED, serverError.status());
            assertTrue(serverError.causes().stream().anyMatch(cause -> cause.startsWith(HTTP_ERROR) && cause.contains("[500]")),
                    serverError.causes()::toString);
        }
    }

    // a 404 is accepted when its body names one of the errors of its accept line, and refused when it names another
    // (the SKE specifications; HttpStatusValidationHandlerTest#thatAStatusWithPredicatesIsASuccessWhenOneHolds)
    @Test
    @Timeout(120)
    void thatA404IsAcceptedWhenItsBodyNamesAnAllowedError() throws Exception {
        String accepts = """
                accept 200
                    accept 404 when xpath '/feil/kode' is "SM-001", "SM-002"
                """;
        try (EngineCase engineCase = statusCase(testServer)) {
            assertEquals(WorkerStatus.COMPLETED, status(engineCase, accepts, 200, NONE));
            assertEquals(WorkerStatus.COMPLETED, status(engineCase, accepts, 404, "SM-001"));
            assertEquals(WorkerStatus.COMPLETED, status(engineCase, accepts, 404, "SM-002"));
            assertEquals(WorkerStatus.FAILED, status(engineCase, accepts, 404, "SM-003"));
        }
    }

    // a code accepted without a condition in one accept line passes whatever the body, also when another accept line
    // has a condition for it (F13)
    @Test
    @Timeout(120)
    void thatACodeAcceptedWithoutAConditionPassesWhateverTheBody() throws Exception {
        String accepts = """
                accept 200..299
                    accept 404, 410 when xpath '/feil/kode' is "A", "B"
                    accept 410
                """;
        try (EngineCase engineCase = statusCase(testServer)) {
            assertEquals(WorkerStatus.COMPLETED, status(engineCase, accepts, 404, "A"));
            assertEquals(WorkerStatus.FAILED, status(engineCase, accepts, 404, "C"));
            assertEquals(WorkerStatus.COMPLETED, status(engineCase, accepts, 410, "C"));
        }
    }

    // a code dc does not know (429) is refused and reported with its number
    // (HttpStatusValidationHandlerTest#thatACodeThatIsNotKnownIsRefusedAndReportedWithItsNumber)
    @Test
    @Timeout(120)
    void thatACodeThatIsNotKnownIsRefusedAndReportedWithItsNumber() throws Exception {
        try (EngineCase engineCase = statusCase(testServer)) {
            Ending ending = ending(engineCase, "accept 200", 429, NONE);

            assertEquals(WorkerStatus.FAILED, ending.status());
            List<String> causes = ending.causes();
            assertTrue(causes.stream().anyMatch(cause -> cause.startsWith(HTTP_ERROR) && cause.contains("[429]")), causes::toString);
        }
    }
}
