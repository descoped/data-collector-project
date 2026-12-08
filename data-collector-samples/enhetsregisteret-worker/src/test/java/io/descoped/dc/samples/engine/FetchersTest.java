package io.descoped.dc.samples.engine;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.descoped.dc.api.content.ContentStore;
import io.descoped.dc.api.content.ContentStoreInitializer;
import io.descoped.dc.api.plan.Diagnostic;
import io.descoped.dc.core.executor.DryRun;
import io.descoped.dc.core.executor.SpecificationCheck;
import io.descoped.dc.core.executor.Worker;
import io.descoped.dc.samples.ExampleSpecifications;
import io.descoped.dc.test.fetch.FilesFetcher;
import io.descoped.dc.test.stream.StreamSnapshot;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A request fetches through the fetcher it names, {@code fetch with}, in place of {@code http}: the test fetcher
 * {@link FilesFetcher} ({@code files 1}), registered in this module's test resources as a deployment registers its own,
 * answers from a folder of files with no status. What it fetches is stored with a manifest that has its
 * {@code fetch-info} and no {@code http-info}; a fetcher dc does not have, wrong options, and a request through it with
 * a login or a signer are refused before the run; and a dry run calls no fetcher and masks as for {@code http}. The
 * URLs name a host that is never asked: the fetcher reads files.
 */
class FetchersTest {

    static final ObjectMapper JSON = new ObjectMapper();
    static final String SECRET = "files-s3cr3t";

    // a list of two items, streamed from the file of the page; each item's detail, which accepts 500 only: a fetch
    // without a status passes whatever accept says
    static final String SPECIFICATION = """
            specification FILES "fetched from files" {
              uses api 1, jq 1, files 1
              topic "files"

              get page "https://site.example.test/list.json" {
                fetch with files(root = '%1$s')
                items json-items key jq '.id' {
                  store entry
                  call detail(id = jq '.id')
                }
              }

              get detail(id) "https://site.example.test/items/${id}.json" {
                fetch with files(root = '%1$s')
                accept 500
                store detail
              }
            }
            """;

    static Path site(Path folder) throws IOException {
        Files.writeString(folder.resolve("list.json"), "[{\"id\": \"1\"}, {\"id\": \"2\"}]");
        Files.createDirectories(folder.resolve("items"));
        Files.writeString(folder.resolve("items/1.json"), "{\"id\": \"1\", \"name\": \"one\"}");
        Files.writeString(folder.resolve("items/2.json"), "{\"id\": \"2\", \"name\": \"two\"}");
        return folder;
    }

    static String text(String specification, Path root) {
        return specification.formatted(root.toAbsolutePath().toString());
    }

    static List<String> codes(String text) {
        return SpecificationCheck.of(ExampleSpecifications.read("files.dc", text)).diagnostics().stream()
                .map(Diagnostic::code).toList();
    }

    // each position has the item from the page and its detail, each with a manifest that has the fetcher's fetch-info,
    // the URL it ended at and what it reports, its content type by the file's ending, and no http-info
    @Test
    @Timeout(60)
    void thatWhatAFetcherFetchesIsStoredWithItsFetchInfo(@TempDir Path folder) throws Exception {
        Path root = site(folder);
        Map<String, String> configuration = Map.of(
                "content.stream.connector", "rawdata",
                "rawdata.client.provider", "memory");
        try (ContentStore store = ContentStoreInitializer.open("rawdata",
                configuration)) {
            Worker.newBuilder()
                    .specification(ExampleSpecifications.read("files.dc", text(SPECIFICATION, root)))
                    .configuration(configuration)
                    .contentStore(store)
                    .keepContentStoreOpenOnWorkerCompletion(true)
                    .build()
                    .run();

            List<String> lines = StreamSnapshot.read(store, "files").lines().toList();
            assertEquals(List.of("position 1", "position 2"),
                    lines.stream().filter(line -> line.startsWith("position ")).toList());
            List<JsonNode> manifests = new ArrayList<>();
            for (String line : lines) {
                if (line.startsWith("  manifest ")) {
                    manifests.add(JSON.readTree(line.substring("  manifest ".length())));
                }
            }
            assertEquals(4, manifests.size(), lines::toString);
            for (JsonNode manifest : manifests) {
                assertFalse(manifest.has("http-info"), manifest::toString);
                JsonNode info = manifest.get("fetch-info");
                assertEquals(FilesFetcher.NAME, info.get("fetcher").asText(), manifest::toString);
                assertFalse(info.has("status"), "a fetch from files has no status: " + manifest);
                assertEquals("application/json", manifest.get("metadata").get("content-type").asText());
            }
            JsonNode detail = manifests.stream().filter(manifest -> manifest.get("metadata").get("content-key")
                    .asText().equals("detail")).findFirst().orElseThrow();
            String url = detail.get("metadata").get("url").asText();
            assertTrue(url.equals("https://site.example.test/items/1.json")
                    || url.equals("https://site.example.test/items/2.json"), url);
            assertEquals(url, detail.get("fetch-info").get("final-url").asText());
            assertEquals(url.substring(url.indexOf("items/")),
                    detail.get("fetch-info").get("details").get("path").asText());
            JsonNode entry = manifests.stream().filter(manifest -> manifest.get("metadata").get("content-key")
                    .asText().equals("entry")).findFirst().orElseThrow();
            assertEquals("https://site.example.test/list.json", entry.get("fetch-info").get("final-url").asText());
        }
    }

    // a fetch that ends at another URL than the request's is held as a redirect's hop is: one at an address dc does
    // not reach (here a metadata address, which the text does not write) fails the request, with no other attempt,
    // and nothing it gave is taken
    @Test
    @Timeout(60)
    void thatAFetchThatEndsAtAnAddressDcDoesNotReachFailsTheRequest() {
        String journal = java.util.UUID.randomUUID().toString();
        String text = """
                specification ENDED "ended elsewhere" {
                  uses api 1, jq 1, scripted 1
                  topic "ended"

                  get page "https://site.example.test/items.json" {
                    fetch with scripted(status = '200', endsAt = 'http://169.254.169.254/latest/meta-data')
                    items jq '.[]' key jq '.id' {
                      store entry
                    }
                  }
                }
                """;
        Worker worker = Worker.newBuilder()
                .specification(ExampleSpecifications.read("ended.dc", text))
                .configuration(Map.of(io.descoped.dc.test.fetch.ScriptedFetcher.JOURNAL_KEY, journal))
                .build();
        RuntimeException failure = org.junit.jupiter.api.Assertions.assertThrows(RuntimeException.class, worker::run);
        assertTrue(chain(failure).contains("169.254.169.254"), () -> chain(failure));
        assertEquals(1, io.descoped.dc.test.fetch.ScriptedFetcher.journal(journal).calls().size(),
                "a refused address is not tried again");
    }

    // an attempt that fails is logged with the class of its failure and the reason a fetcher gave in a
    // FetchFailedException, which the fetcher wrote itself; no other message, which may hold a URL's query
    @Test
    @Timeout(60)
    void thatAFailedAttemptIsLoggedWithItsClassAndTheFetchersReason() throws Exception {
        String journal = java.util.UUID.randomUUID().toString();
        String text = """
                specification RETRIED "retried" {
                  uses api 1, jq 1, scripted 1
                  topic "retried"

                  get page "https://site.example.test/items.json?token=q" {
                    fetch with scripted(status = '200', failures = 1, body = '{"items": []}')
                    items jq '.items[]' key jq '.id' {
                      store entry
                    }
                  }
                }
                """;
        try (io.descoped.dc.test.log.CapturedLog log = io.descoped.dc.test.log.CapturedLog.open(
                "io.descoped.dc.core.engine")) {
            Worker.newBuilder()
                    .specification(ExampleSpecifications.read("retried.dc", text))
                    .configuration(Map.of(io.descoped.dc.test.fetch.ScriptedFetcher.JOURNAL_KEY, journal))
                    .build()
                    .run();
            List<String> retried = log.lines().stream().filter(line -> line.contains("Request error occurred"))
                    .toList();
            assertEquals(1, retried.size(), log.lines()::toString);
            assertTrue(retried.getFirst().contains("io.descoped.dc.api.fetch.FetchFailedException: The scripted"
                    + " fetcher fails call 1"), retried::toString);
            assertFalse(retried.getFirst().contains("token=q"), "no query of the URL: " + retried);
        }
        assertEquals(2, io.descoped.dc.test.fetch.ScriptedFetcher.journal(journal).calls().size());
    }

    private static String chain(Throwable failure) {
        StringBuilder messages = new StringBuilder();
        for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
            messages.append(cause.getMessage()).append('\n');
        }
        return messages.toString();
    }

    // a fetcher the uses line names and dc does not have, http named, and a name of another kind of feature: none is
    // a fetcher dc has, and nothing runs
    @Test
    void thatAFetcherDcDoesNotHaveIsRefusedBeforeTheRun(@TempDir Path folder) throws Exception {
        String text = text(SPECIFICATION, site(folder));
        assertEquals(List.of(), codes(text));
        assertTrue(codes(text.replace("files 1", "files 1, archive 1").replace("fetch with files(",
                "fetch with archive(")).contains("spec.unknown-feature"));
        assertEquals(List.of("fetch.unknown"), codes(text.replace("fetch with files(root = '" + folder
                .toAbsolutePath() + "')", "fetch with http()")).stream().distinct().toList());
        assertEquals(List.of("fetch.unknown"), codes(text.replace("fetch with files(", "fetch with jq(")).stream()
                .distinct().toList());
    }

    // an option the fetcher does not take, one it requires left out, a value of another type, and a folder that is
    // not there, which the fetcher's own check finds: each is fetch.options, before the run
    @Test
    void thatAWrongOptionIsRefusedBeforeTheRun(@TempDir Path folder) throws Exception {
        String text = text(SPECIFICATION, site(folder));
        String root = "root = '" + folder.toAbsolutePath() + "'";
        assertEquals(List.of("fetch.options"), codes(text.replace(root, "folder = 'site'")).stream().distinct()
                .toList());
        assertEquals(List.of("fetch.options"), codes(text.replace(root, "")).stream().distinct().toList());
        assertEquals(List.of("fetch.options"), codes(text.replace(root, "root = 2")).stream().distinct().toList());
        assertEquals(List.of("fetch.options"), codes(text.replace(root, "root = '" + folder.resolve("none")
                .toAbsolutePath() + "'")).stream().distinct().toList());
    }

    // a request through another fetcher than http has no login and no signer, and the source's signer does not sign
    // it: a fetcher may make requests of its own, which dc cannot sign
    @Test
    void thatARequestThroughAFetcherWithALoginOrASignerIsRefusedBeforeTheRun(@TempDir Path folder) throws Exception {
        Path root = site(folder);
        String login = text("""
                specification FILES "fetched from files" {
                  uses api 1, auth 1, jq 1, files 1
                  topic "files"

                  auth site {
                    post "https://site.example.test/token" {
                      next token = jq '.token'
                    }
                    header Authorization = "Bearer ${token}"
                    for "https://site.example.test"
                  }

                  get page "https://site.example.test/items/1.json" {
                    auth site
                    fetch with files(root = '%1$s')
                    items jq '.' key jq '.id' {
                      store page
                    }
                  }
                }
                """, root);
        assertEquals(List.of("fetch.credentials"), codes(login));
        String signed = text("""
                specification FILES "fetched from files" {
                  uses api 1, jq 1, files 1, hmac 1
                  topic "files"
                  source "https://site.example.test" {
                    signed by hmac.sha256(keyId = 'k', secret = setting 'hmac.secret')
                  }

                  get page "/items/1.json" {
                    fetch with files(root = '%1$s')
                    items jq '.' key jq '.id' {
                      store page
                    }
                  }
                }
                """, root);
        assertEquals(List.of("fetch.credentials"), codes(signed));
    }

    // a dry run calls no fetcher: the saved response is the answer, and the URL is masked as for http
    @Test
    @Timeout(60)
    void thatADryRunOfARequestThroughAFetcherMasksAsForHttp(@TempDir Path folder) throws Exception {
        String text = text("""
                specification FILES "fetched from files" {
                  uses api 1, jq 1, files 1
                  topic "files"
                  parameter apiKey = setting 'files.key'

                  get page "https://site.example.test/list.json?apiKey=${apiKey}" {
                    fetch with files(root = '%1$s')
                    items jq '.items[]' key jq '.id' {
                      store entry
                    }
                  }
                }
                """, folder);
        DryRun.Result result = DryRun.run(ExampleSpecifications.read("files.dc", text), "page",
                new DryRun.SavedResponse(200, Map.of("Content-Type", List.of("application/json")),
                        "{\"items\": [{\"id\": \"9\"}]}".getBytes(StandardCharsets.UTF_8)), Map.of(), Map.of(),
                Map.of("spec.files.key", SECRET));

        assertNull(result.failure(), result.failure());
        assertEquals("https://site.example.test/list.json?apiKey=****", result.request().url());
        assertEquals(1, result.items().size());
        assertEquals("application/json", result.items().getFirst().stored().getFirst().contentType());
        assertFalse(result.toString().contains(SECRET), result::toString);
    }
}
