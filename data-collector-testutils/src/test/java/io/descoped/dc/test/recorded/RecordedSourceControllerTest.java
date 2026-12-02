package io.descoped.dc.test.recorded;

import io.descoped.dc.test.client.TestClient;
import io.descoped.dc.test.server.TestServerExtension;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import javax.inject.Inject;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

@ExtendWith(TestServerExtension.class)
class RecordedSourceControllerTest {

    @Inject
    TestClient client;

    // the path and the query are matched as they were sent, both encoded; repeated answers are given in order
    @Test
    void thatAnEncodedTargetIsMatchedAsSentAndItsAnswersComeInOrder() {
        RecordedSource.reset("encoded");
        assertEquals("first", client.get("/recorded/encoded/a%20b?q=a%20b").expect200Ok().body());
        assertEquals("second", client.get("/recorded/encoded/a%20b?q=a%20b").expect200Ok().body());
        assertEquals("second", client.get("/recorded/encoded/a%20b?q=a%20b").expect200Ok().body(), "the last answer again");
        client.get("/recorded/encoded/a%20b?q=a+b").expect404NotFound();
        assertEquals(List.of("GET /a%20b?q=a%20b", "GET /a%20b?q=a%20b", "GET /a%20b?q=a%20b", "MISS GET /a%20b?q=a+b"),
                RecordedSource.requests("encoded"));
    }

    @Test
    void thatARecordingThatCannotBeReadAnswersEveryRequestWithAMiss() {
        RecordedSource.reset("absent");
        client.get("/recorded/absent/x").expect404NotFound();
        assertEquals(List.of("MISS GET /x"), RecordedSource.requests("absent"));
    }

    @Test
    void thatABodyOutsideTheRecordingsFolderIsRefused() {
        RecordedSource.reset("escaping");
        client.get("/recorded/escaping/x").expect404NotFound();
        assertEquals(List.of("MISS GET /x"), RecordedSource.requests("escaping"));
    }
}
