package io.descoped.dc.collectors.sirius.simulator;

import io.descoped.dc.testkit.simulator.SourceHost;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/*
 * The answers of the simulated Sirius that the golden runs do not reach: JSON by default, the end of the list, and the
 * refusals of bad input. The source is served on the kit's host, and asked with a plain client.
 */
class SiriusSourceTest {

    static final String FASTSATT = SiriusSource.BASE + "/fastsatt";

    final SiriusSource sirius = new SiriusSource("https://sirius.example.com");
    final SourceHost host = SourceHost.start().serve("sirius", sirius);

    @AfterEach
    void close() {
        host.close();
    }

    URI uri(String path) {
        return URI.create(host.url("sirius") + path);
    }

    HttpResponse<String> get(String path) throws IOException, InterruptedException {
        try (HttpClient client = HttpClient.newHttpClient()) {
            return client.send(HttpRequest.newBuilder(uri(path)).GET().build(), HttpResponse.BodyHandlers.ofString());
        }
    }

    @Test
    void thatTheEventListIsJsonByDefaultAndEndsWithAnEmptyList() throws Exception {
        HttpResponse<String> page = get(FASTSATT + "/hendelser/?fraSekvensnummer=149&antall=100");
        assertEquals(200, page.statusCode());
        assertTrue(page.body().startsWith("{\"hendelser\":[{\"sekvensnummer\":149,"), page.body());
        assertTrue(page.body().contains("\"sekvensnummer\":150,"), "a short page is the end");
        assertEquals("{\"hendelser\":[]}", get(FASTSATT + "/hendelser/?fraSekvensnummer=151&antall=100").body());
    }

    @Test
    void thatBadInputIsRefusedWithItsCode() throws Exception {
        assertCode(400, "FA-001", get(FASTSATT + "/hendelser/?antall=100"));
        assertCode(400, "FA-002", get(FASTSATT + "/hendelser/?fraSekvensnummer=0&antall=100"));
        assertCode(400, "FA-003", get(FASTSATT + "/hendelser/?fraSekvensnummer=1"));
        assertCode(400, "FA-004", get(FASTSATT + "/hendelser/?fraSekvensnummer=1&antall=0"));
        String person = SiriusSource.personId(0);
        assertCode(400, "SM-003", get(FASTSATT + "/skatt/2018/" + person));
        assertCode(400, "SM-006", get(FASTSATT + "/ssb/2018/123"));
        assertCode(400, "SM-008", get(FASTSATT + "/ssb/2017/" + person));
        assertCode(400, "SM-012", get(FASTSATT + "/ssb/2018/" + person + "?gjelderPaaTidspunkt=igaar"));
        assertCode(404, "SM-004", get(SiriusSource.BASE + "/endelig/hendelser/?fraSekvensnummer=1&antall=1"));
        assertEquals(200, get(FASTSATT + "/ssb/2018/" + person).statusCode());
        try (HttpClient client = HttpClient.newHttpClient()) {
            assertCode(405, "FA-405", client.send(HttpRequest.newBuilder(uri(FASTSATT + "/hendelser/"))
                    .POST(HttpRequest.BodyPublishers.noBody()).build(), HttpResponse.BodyHandlers.ofString()));
        }
    }

    static void assertCode(int status, String code, HttpResponse<String> response) {
        assertEquals(status, response.statusCode(), response.body());
        assertTrue(response.body().startsWith("{\"kode\":\"" + code + "\",\"melding\":"), response.body());
    }
}
