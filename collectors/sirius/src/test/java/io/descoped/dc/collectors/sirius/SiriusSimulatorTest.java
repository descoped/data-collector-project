package io.descoped.dc.collectors.sirius;

import io.descoped.dc.test.server.TestServer;
import io.descoped.dc.test.server.TestServerExtension;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import javax.inject.Inject;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/*
 * The answers of the simulated Sirius that the golden runs do not reach: JSON by default, the end of the list, and the
 * refusals of bad input. A plain client, because TestClient adds the test server's own Authorization header.
 */
@ExtendWith(TestServerExtension.class)
class SiriusSimulatorTest {

    static final String BASE = "/simulated/sirius" + SiriusSimulator.BASE + "/fastsatt";

    @Inject
    TestServer testServer;

    @BeforeEach
    void reset() {
        SiriusSources.sirius().reset();
    }

    HttpResponse<String> get(String uri) throws IOException, InterruptedException {
        try (HttpClient client = HttpClient.newHttpClient()) {
            return client.send(HttpRequest.newBuilder(URI.create(testServer.testURL(uri))).GET().build(), HttpResponse.BodyHandlers.ofString());
        }
    }

    @Test
    void thatTheEventListIsJsonByDefaultAndEndsWithAnEmptyList() throws Exception {
        HttpResponse<String> page = get(BASE + "/hendelser/?fraSekvensnummer=149&antall=100");
        assertEquals(200, page.statusCode());
        assertTrue(page.body().startsWith("{\"hendelser\":[{\"sekvensnummer\":149,"), page.body());
        assertTrue(page.body().contains("\"sekvensnummer\":150,"), "a short page is the end");
        assertEquals("{\"hendelser\":[]}", get(BASE + "/hendelser/?fraSekvensnummer=151&antall=100").body());
    }

    @Test
    void thatBadInputIsRefusedWithItsCode() throws Exception {
        assertCode(400, "FA-001", get(BASE + "/hendelser/?antall=100"));
        assertCode(400, "FA-002", get(BASE + "/hendelser/?fraSekvensnummer=0&antall=100"));
        assertCode(400, "FA-003", get(BASE + "/hendelser/?fraSekvensnummer=1"));
        assertCode(400, "FA-004", get(BASE + "/hendelser/?fraSekvensnummer=1&antall=0"));
        String person = SiriusSimulator.personId(0);
        assertCode(400, "SM-003", get(BASE + "/skatt/2018/" + person));
        assertCode(400, "SM-006", get(BASE + "/ssb/2018/123"));
        assertCode(400, "SM-008", get(BASE + "/ssb/2017/" + person));
        assertCode(400, "SM-012", get(BASE + "/ssb/2018/" + person + "?gjelderPaaTidspunkt=igaar"));
        assertCode(404, "SM-004", get("/simulated/sirius" + SiriusSimulator.BASE + "/endelig/hendelser/?fraSekvensnummer=1&antall=1"));
        assertEquals(200, get(BASE + "/ssb/2018/" + person).statusCode());
        try (HttpClient client = HttpClient.newHttpClient()) {
            assertCode(405, "FA-405", client.send(HttpRequest.newBuilder(URI.create(testServer.testURL(BASE + "/hendelser/")))
                    .POST(HttpRequest.BodyPublishers.noBody()).build(), HttpResponse.BodyHandlers.ofString()));
        }
    }

    static void assertCode(int status, String code, HttpResponse<String> response) {
        assertEquals(status, response.statusCode(), response.body());
        assertTrue(response.body().startsWith("{\"kode\":\"" + code + "\",\"melding\":"), response.body());
    }
}
