package io.descoped.dc.collectors.freg.simulator;

import io.descoped.dc.simulator.maskinporten.MaskinportenIssuer;
import io.descoped.dc.testkit.simulator.SourceHost;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.List;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/*
 * The answers of the simulated Folkeregisteret that the golden runs do not reach: JSON by default, the parts, the
 * extract's ends, and the refusals. The register is served on the kit's host, and asked with a plain client.
 */
class FolkeregisteretTest {

    static final String OMH = Folkeregisteret.OMH;
    static final String BRSV = Folkeregisteret.BRSV;
    static final String XML = "application/xml";

    final Folkeregisteret register = new Folkeregisteret(List.of("https://freg.example.com"), new MaskinportenIssuer());
    final SourceHost host = SourceHost.start().serve("freg", register);

    @AfterEach
    void close() {
        host.close();
    }

    HttpResponse<String> get(String uri, String... headers) throws IOException, InterruptedException {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create(host.url("freg") + uri)).GET();
        if (headers.length > 0) {
            request.headers(headers);
        }
        try (HttpClient client = HttpClient.newHttpClient()) {
            return client.send(request.build(), HttpResponse.BodyHandlers.ofString());
        }
    }

    @Test
    void thatTheFeedIsJsonByDefaultAndAtomForXml() throws Exception {
        HttpResponse<String> json = get(OMH + "/hendelser/feed?seq=24");
        assertEquals(200, json.statusCode());
        assertTrue(json.body().startsWith("[{\"sekvensnummer\":24,\"hendelse\":{\"folkeregisteridentifikator\":"), json.body());
        HttpResponse<String> atom = get(OMH + "/hendelser/feed?seq=24", "Accept", XML);
        assertTrue(atom.body().contains("<ns2:sekvensnummer>25</ns2:sekvensnummer>"));
        assertTrue(atom.body().contains("feed?seq=26'"), "next is the last + 1");
        HttpResponse<String> end = get(OMH + "/hendelser/feed?seq=26", "Accept", XML);
        assertFalse(end.body().contains("<entry"));
        assertFalse(end.body().contains("rel='next'"));
    }

    @Test
    void thatPartsChooseTheInformation() throws Exception {
        String person = OMH + "/personer/" + Folkeregisteret.personId(0);
        String basis = get(person, "Accept", XML).body();
        assertTrue(basis.startsWith("<?xml version=\"1.0\" encoding=\"UTF-8\"?><folkeregisterperson xmlns=\"" + Folkeregisteret.PERSON_NAMESPACE + "\">"));
        assertFalse(basis.contains("<erGjeldende>false</erGjeldende>"), "no history without the part");
        assertTrue(get(person + "?part=historikk", "Accept", XML).body().contains("<erGjeldende>false</erGjeldende>"));
        String one = get(person + "?part=kjoenn").body();
        assertTrue(one.startsWith("{\"identifikasjonsnummer\":[{"), "a property comes with identifikasjonsnummer: " + one);
        assertTrue(one.endsWith(",\"kjoenn\":[{\"ajourholdstidspunkt\":\"2026-02-02T08:01+01:00\",\"erGjeldende\":true,\"kilde\":\"simulert\",\"kjoenn\":\"kvinne\"}]}"), one);
        assertFalse(one.contains("\"navn\""), "only the property named");
        assertTrue(get(person + "?part=historikk&part=navn").body().contains("Simulert-Endret"), "historikk with a property gives its history");
        assertEquals(406, get(person + "?part=nothing").statusCode());
    }

    @Test
    void thatAnExtractEndsWithAnEmptyObject() throws Exception {
        String job = get(OMH + "/uttrekk/komplett?feedsekvensnr=999").body();
        String jobId = job.substring(job.indexOf("\"jobbId\":\"") + 10, job.indexOf("\",\"feilmelding\""));
        assertTrue(job.endsWith("\"feilmelding\":null}"), job);
        assertTrue(get(OMH + "/uttrekk/" + jobId + "/batch/2").body().startsWith("{\"dokumentidentifikator\":["), "a number above the last is the last");
        assertEquals("{}", get(OMH + "/uttrekk/" + jobId + "/batch/3").body(), "from the last event: the 10 documents valid then");
        String all = get(OMH + "/uttrekk/komplett?feedsekvensnr=0").body();
        String allId = all.substring(all.indexOf("\"jobbId\":\"") + 10, all.indexOf("\",\"feilmelding\""));
        String last = get(OMH + "/uttrekk/" + allId + "/batch/6").body();
        assertTrue(last.matches("\\{\"dokumentidentifikator\":\\[\"[0-9a-f]{32}\"]}"), "from 0: 25 documents, so batch 6 holds one: " + last);
        assertEquals("{}", get(OMH + "/uttrekk/" + allId + "/batch/7").body());
        assertEquals(410, get(OMH + "/uttrekk/00000000-0000-0000-0000-000000000000/batch/0").statusCode());
    }

    @Test
    void thatABadRequestIsRefused() throws Exception {
        assertEquals(401, get(BRSV + "/hendelser/feed?seq=1").statusCode(), "the Svalbard register needs a token");
        assertEquals(401, get(OMH + "/hendelser/feed?seq=1", "Authorization", "Bearer not-a-simulated-token").statusCode());
        assertEquals(400, get(OMH + "/hendelser/feed").statusCode());
        assertEquals(400, get(OMH + "/uttrekk/komplett?feedsekvensnr=x").statusCode());
        assertEquals(404, get(OMH + "/hendelser/" + "0".repeat(32)).statusCode());
        assertEquals(404, get(OMH + "/personer/00000000000").statusCode());
        assertEquals(404, get(OMH + "/personer/arkiv/" + "0".repeat(32)).statusCode());
        assertEquals(406, get(OMH + "/hendelser/feed?seq=1", "Accept", "text/html").statusCode());
        assertEquals(406, get(OMH + "/hendelser/feed?seq=1", "Accept", "*/*").statusCode(), "only the three documented types");
        assertTrue(get(OMH + "/personer/00000000000").body().startsWith("{\"kode\":\"FREG-404\",\"melding\":"));
        assertEquals(404, get("/folkeregisteret/other").statusCode());
    }
}
