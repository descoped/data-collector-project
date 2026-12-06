package io.descoped.dc.samples.query;

import com.sun.net.httpserver.HttpServer;
import io.descoped.dc.api.content.ContentStore;
import io.descoped.dc.api.content.ContentStoreInitializer;
import io.descoped.dc.api.plan.Diagnostic;
import io.descoped.dc.core.executor.SpecificationCheck;
import io.descoped.dc.core.executor.Worker;
import io.descoped.dc.samples.ExampleSpecifications;
import io.descoped.dc.test.stream.StreamSnapshot;
import io.descoped.service.provider.api.ProviderConfigurator;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Adding a query language is one class and one service line: {@link LinesLanguage} is registered in this module's
 * test resources, on the class path, as a deployment registers its own, and a text uses it by its name. Its items are
 * split, keyed by a pipeline that gives one of its values to a regular expression, and stored as the language writes
 * them. The test is here and not in data-collector-core: core's tests are patched into its named module, where the
 * service loader does not read {@code META-INF/services}.
 */
class QueryLanguageProviderTest {

    static final String ORIGIN = "https://api.example.test";
    static final String BODY = "books 2\nbook 1 Dune\nbook 2 Emma\n";

    static final String SPECIFICATION = """
            specification LINES "lines" {
              uses api 1, regex 1, lines 1
              topic "lines"

              get list "https://api.example.test/list" {
                items lines 'book ' key lines 'book ' | regex '^[0-9]+' {
                  store item
                }
              }
            }
            """;

    @Test
    void thatTheCheckFindsTheLanguageByItsName() {
        SpecificationCheck check = SpecificationCheck.of(ExampleSpecifications.read("lines.dc", SPECIFICATION));
        assertEquals(List.of(), check.diagnostics());

        List<Diagnostic> unknown = SpecificationCheck.of(ExampleSpecifications.read("lines.dc",
                SPECIFICATION.replace("key lines", "key words").replace("lines 1", "lines 1, words 1")))
                .diagnostics();
        assertEquals(1, unknown.size(), unknown::toString);
        assertEquals("spec.unknown-feature", unknown.getFirst().code());
        assertEquals("The feature words is not one dc has: it has api 1, auth 1, css 1, jq 1, lines 1.2, regex 1,"
                + " xpath 1, sign 1, hmac 1, jws 1, files 1, scripted 1", unknown.getFirst().message());
    }

    // a name on the uses line of the other kind is not one the text may use as this kind: the check says what it is
    @Test
    void thatAFeatureOfTheOtherKindIsSaidToBeWhatItIs() {
        List<Diagnostic> query = SpecificationCheck.of(ExampleSpecifications.read("lines.dc",
                SPECIFICATION.replace("key lines", "key sign").replace("lines 1", "lines 1, sign 1"))).diagnostics();
        assertEquals(1, query.size(), query::toString);
        assertEquals("spec.not-in-uses", query.getFirst().code());
        assertEquals("A query in sign: sign is a provider of functions, not a query language",
                query.getFirst().message());

        List<Diagnostic> call = SpecificationCheck.of(ExampleSpecifications.read("lines.dc",
                SPECIFICATION.replace("/list\"", "/list?s=${lines.f()}\""))).diagnostics();
        assertEquals(1, call.size(), call::toString);
        assertEquals("spec.not-in-uses", call.getFirst().code());
        assertEquals("The call lines.f: lines is a query language, not a provider of functions",
                call.getFirst().message());
    }

    @Test
    @Timeout(60)
    void thatARunSplitsKeysAndStoresByTheLanguage() throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/list", exchange -> {
            byte[] bytes = BODY.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "text/plain");
            exchange.sendResponseHeaders(200, bytes.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(bytes);
            }
        });
        server.start();
        Map<String, String> configuration = Map.of(
                "content.stream.connector", "rawdata",
                "rawdata.client.provider", "memory",
                "data.collector.http.hostMapping", ORIGIN + "=http://" + server.getAddress().getHostString() + ":"
                        + server.getAddress().getPort());
        try (ContentStore store = ProviderConfigurator.configure(ContentStoreInitializer.class, "rawdata", configuration)) {
            Worker.newBuilder()
                    .specification(ExampleSpecifications.read("lines.dc", SPECIFICATION))
                    .configuration(configuration)
                    .contentStore(store)
                    .keepContentStoreOpenOnWorkerCompletion(true)
                    .build()
                    .run();

            List<String> lines = StreamSnapshot.read(store, "lines").lines().toList();
            assertEquals(List.of("position 1", "position 2"),
                    lines.stream().filter(line -> line.startsWith("position ")).toList());
            assertTrue(lines.contains("  content item sha256:" + sha256("book 1 Dune") + " 11 bytes"), lines::toString);
            assertTrue(lines.contains("  content item sha256:" + sha256("book 2 Emma") + " 11 bytes"), lines::toString);
        } finally {
            server.stop(0);
        }
    }

    static String sha256(String text) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8)));
    }
}
