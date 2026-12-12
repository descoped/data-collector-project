package io.descoped.dc.testkit;

import io.descoped.dc.testkit.key.TestKey;
import io.descoped.dc.testkit.simulator.OAuthIssuer;
import io.descoped.dc.testkit.simulator.RecordedSource;
import io.descoped.dc.testkit.simulator.ScriptedSource.Answer;
import io.descoped.dc.testkit.simulator.SimulatedSite;
import io.descoped.dc.testkit.simulator.SimulatedSite.Page;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/*
 * What a case gives its runs beside the scripted source: sources served for their origins (an issuer, a recording, a
 * site laid out after it is served), a folder of certificate bundles, a clock and keys of configuration in bulk.
 */
@Timeout(value = 60, unit = TimeUnit.SECONDS)
class ServedSourcesTest {

    static final String LOGIN = "https://login.example.test";
    static final String API = "https://api.example.test";
    static final String SECRET = "the client's secret";

    static final String RECORDS = """
            specification RECORDS "Records by the client credentials grant" {
              uses api 1, auth 1, jq 1
              topic "records"

              source "https://api.example.test"

              auth api oauth {
                issuer "https://login.example.test/tenant"
                client id "dc-collector"
                client secret "client-pw"
                grant client credentials
              }

              get records "/records" {
                auth api
                items jq '.records[]' key jq '.id' {
                  store record
                }
              }
            }
            """;

    static final String RECORDING = """
            [{"method": "GET", "target": "/records", "status": 200,
              "headers": {"Content-Type": ["application/json"]}, "body": "records.json"}]
            """;

    static final String PAGES = """
            specification PAGES "Two documents of a site" {
              uses api 1, jq 1
              topic "pages"

              get index "https://www.site.test/index.json" {
                items jq '.ids[]' key jq '.' {
                  store id
                  call more(id = key)
                }
              }

              get more(id) "https://cdn.site.test/${id}.json" {
                store document
              }
            }
            """;

    @Test
    void anIssuerAndARecordingAreServedForTheirOrigins(@TempDir Path directory) throws IOException,
            InterruptedException {
        Path recorded = Files.createDirectories(directory.resolve("recorded"));
        Files.writeString(recorded.resolve(RecordedSource.RECORDING), RECORDING);
        Files.writeString(recorded.resolve("records.json"), "{\"records\": [{\"id\": \"r1\"}, {\"id\": \"r2\"}]}");
        OAuthIssuer issuer = new OAuthIssuer(LOGIN, "/tenant").client("dc-collector", SECRET);
        RecordedSource records = RecordedSource.of(recorded, API);

        try (SpecificationCase engineCase = SpecificationCase.open().serve(issuer, records)
                .secrets(directory, Map.of("client-pw", SECRET)).bindIssuers("client-pw", issuer.issuer())) {
            engineCase.run(RECORDS).assertCompleted();

            assertEquals(List.of("r1", "r2"), engineCase.positions("records"));
            assertEquals(1, issuer.issued());
            assertEquals(List.of(), issuer.refusals());
            assertEquals(List.of("GET /records"), records.requests());
            assertEquals(List.of(), engineCase.source().requests(), "the scripted source got nothing");
        }
    }

    // a site answers for the origins of its URLs, those given after it is served too: each request reaches it with the
    // origin it was sent to
    @Test
    void aSiteIsServedForEveryOriginItIsLaidOutWith() throws InterruptedException {
        SimulatedSite site = new SimulatedSite()
                .page("https://www.site.test/index.json", Page.of("application/json", "{\"ids\": [\"a\"]}".getBytes()));
        try (SpecificationCase engineCase = SpecificationCase.open().serve(site)) {
            site.page("https://cdn.site.test/a.json", Page.of("application/json", "{\"a\": 1}".getBytes()));

            engineCase.run(PAGES).assertCompleted();

            assertEquals(List.of("GET https://www.site.test/index.json", "GET https://cdn.site.test/a.json"),
                    site.requests());
            assertEquals("{\"a\": 1}", engineCase.messages("pages").getFirst().text("document"));
        }
    }

    @Test
    void anOriginIsServedOnce() {
        RecordedSource first = recording(API);
        try (SpecificationCase engineCase = SpecificationCase.open().serve(first)) {
            engineCase.serve(first);
            assertThrows(IllegalArgumentException.class, () -> engineCase.serve(recording("https://API.example.test:443")));
            assertThrows(IllegalArgumentException.class, () -> engineCase.serve(recording(SpecificationCase.ORIGIN)));
            assertThrows(IllegalArgumentException.class, () -> engineCase.serve(recording(API + "/path")));
            assertThrows(IllegalArgumentException.class, () -> engineCase.serve(recording("ftp://files.test")));
        }
    }

    // an origin the case maps and serves would have two answers: the case builds no worker, whichever came first
    @Test
    void anOriginIsServedOrMappedNeverBoth() {
        try (SpecificationCase engineCase = SpecificationCase.open().scripted(API).serve(recording(API))) {
            IllegalStateException refused = assertThrows(IllegalStateException.class, () -> engineCase.build(RECORDS));
            assertEquals(API + " is both mapped and served: one source answers for it", refused.getMessage());
        }
        try (SpecificationCase engineCase = SpecificationCase.open().serve(recording("https://API.example.test"))
                .map(API + ":443=http://127.0.0.1:1")) {
            assertThrows(IllegalStateException.class, () -> engineCase.build(RECORDS));
        }
    }

    private static RecordedSource recording(String origin) {
        try {
            Path folder = Files.createTempDirectory("recorded");
            Files.writeString(folder.resolve(RecordedSource.RECORDING), "[]");
            return RecordedSource.of(folder, origin);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    static final String CERTIFIED = """
            specification CERTIFIED "A source that asks for a client certificate" {
              uses api 1, jq 1
              topic "certified"

              source "https://source.test" {
                certificate "test-certs"
              }

              get items "/items" {
                items jq '.items[]' key jq '.id' {
                  store item
                }
              }
            }
            """;

    // the worker reads its bundle from the case's folder by the name the text gives it, and a folder without it is
    // refused when the worker is built
    @Test
    void aFolderOfBundlesIsGivenToTheWorkers(@TempDir Path directory) throws IOException, InterruptedException {
        Path empty = Files.createDirectories(directory.resolve("empty"));
        Path folder = Files.createDirectories(directory.resolve("bundles"));
        TestKey.certified("dc-test").bundle(folder, "test-certs");
        try (SpecificationCase engineCase = SpecificationCase.open()) {
            engineCase.source().script(request -> Answer.json("{\"items\": [{\"id\": \"a\"}]}"));
            RuntimeException refused = assertThrows(RuntimeException.class,
                    () -> engineCase.certificates(empty).build(CERTIFIED));
            assertTrue(refused.getMessage().contains("test-certs"), refused::getMessage);

            engineCase.certificates(folder).run(CERTIFIED).assertCompleted();
            assertEquals(List.of("a"), engineCase.positions("certified"));
        }
    }

    static final String CARRIED = """
            specification CARRIED "A window of time" {
              uses api 1, jq 1
              topic "carried"
              parameter since = "2026-01-01T00:00"
              parameter kind = setting 'kind'

              feed changed "https://source.test/times?since=${since}&kind=${kind}&page=${page}" {
                start page = 0
                items jq '.items[]' key jq '.id' {
                  store item
                }
                next page = jq '.next'
                carry since = started minus 10m as "uuuu-MM-dd'T'HH:mm" in "UTC"
              }
            }
            """;

    // the time a pass starts is the case's clock's, which the next pass carries
    @Test
    void aClockAndKeysOfConfigurationAreGivenToTheWorkers() throws InterruptedException {
        Map<String, String> keys = new LinkedHashMap<>();
        keys.put("data.collector.settings.kind", "new");
        keys.put("data.collector.worker.threads", "2");
        try (SpecificationCase engineCase = SpecificationCase.open().configure(keys)
                .clock(Clock.fixed(Instant.parse("2026-03-01T12:00:00Z"), ZoneOffset.UTC))) {
            engineCase.source().script(request -> Answer.json("{\"items\": [{\"id\": \"" + request.query("since")
                    + "\"}], \"next\": null}"));
            engineCase.run(CARRIED).assertCompleted();
            engineCase.run(CARRIED).assertCompleted();

            assertEquals(List.of("GET /times?since=2026-01-01T00:00&kind=new&page=0",
                    "GET /times?since=2026-03-01T11:50&kind=new&page=0"), engineCase.source().lines());
        }
    }
}
