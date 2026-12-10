package io.descoped.dc.core;

import io.descoped.dc.core.executor.DryRun;
import io.descoped.dc.core.executor.WorkerStatus;
import io.descoped.dc.test.server.TestServer;
import io.descoped.dc.test.server.TestServerExtension;
import io.descoped.dc.testkit.simulator.ScriptedSource.Answer;
import io.descoped.dc.testkit.Ending;
import io.descoped.dc.testkit.Message;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import javax.inject.Inject;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.zip.DeflaterOutputStream;
import java.util.zip.GZIPOutputStream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/*
 * What dc does with the documents a source answers with: their kinds, a query of a binary one, the most of a body,
 * content codings, and what the manifest says of a stored response.
 */
@ExtendWith(TestServerExtension.class)
class DocumentsTest {

    static final String TOPIC = "documents";
    static final String ENCODING = "Content-Encoding";
    static final String XLSX = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";
    static final String MANIFEST = "manifest.json";

    // a list of one item, which calls for a document that is stored as the source gives it
    static final String STORE = """
            specification documents "documents" {
              uses api 1, jq 1
              topic "documents"
              source "https://source.test" {}

              get list "/items" {
                items jq '.items[]' key jq '.id' {
                  store item
                  call file(id = jq '.id')
                }
              }

              get file(id) "/files/${id}" {
                store file
              }
            }
            """;

    // a list split by a query, each item stored
    static final String SPLIT = """
            specification documents "documents" {
              uses api 1, jq 1
              topic "documents"

              get list "https://source.test/items" {
                items jq '.items[]' key jq '.id' {
                  store item
                }
              }
            }
            """;

    static final String STREAM = """
            specification documents "documents" {
              uses api 1, jq 1
              topic "documents"

              get list "https://source.test/items" {
                items json-items key jq '.id' {
                  store item
                }
              }
            }
            """;

    @Inject
    TestServer testServer;

    static byte[] utf8(String text) {
        return text.getBytes(StandardCharsets.UTF_8);
    }

    static byte[] gzip(byte[] bytes) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (GZIPOutputStream zipped = new GZIPOutputStream(out)) {
            zipped.write(bytes);
        }
        return out.toByteArray();
    }

    static byte[] deflate(byte[] bytes) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (OutputStream deflated = new DeflaterOutputStream(out)) {
            deflated.write(bytes);
        }
        return out.toByteArray();
    }

    static byte[] xlsx() throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(out)) {
            for (String name : List.of("[Content_Types].xml", "xl/workbook.xml")) {
                zip.putNextEntry(new ZipEntry(name));
                zip.write(utf8("<a/>"));
                zip.closeEntry();
            }
        }
        return out.toByteArray();
    }

    static String sha256(byte[] content) throws NoSuchAlgorithmException {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(content));
    }

    static void answer(EngineCase engineCase, String contentType, byte[] body) {
        engineCase.source().script(request -> new Answer(200, contentType, body, Duration.ZERO));
    }

    // the list, and the document at /files/1
    static void listAndFile(EngineCase engineCase, String contentType, byte[] body) {
        engineCase.source().script(request -> request.path().endsWith("/items")
                ? Answer.json("{\"items\": [{\"id\": \"1\"}]}")
                : new Answer(200, contentType, body, Duration.ZERO));
    }

    // ---- binary documents ----

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "application/pdf | pdf",
            "application/octet-stream | pdf",
            " | pdf"})
    @Timeout(60)
    void thatAPdfIsStoredAsItIsWithItsKind(String contentType, String kind) throws Exception {
        byte[] pdf = utf8("%PDF-1.7\n\0\u0001binary\n%%EOF");
        try (EngineCase engineCase = EngineCase.of(testServer)) {
            listAndFile(engineCase, contentType, pdf);
            engineCase.source().answerHeaders(request -> request.path().endsWith("/items") ? Map.of()
                    : Map.of("Last-Modified", "Mon, 07 Dec 2026 10:00:00 GMT", "ETag", "\"v1\""));
            Ending ending = engineCase.run(STORE);

            assertEquals(WorkerStatus.COMPLETED, ending.status(), ending.causes()::toString);
            Message message = engineCase.messages(TOPIC).getFirst();
            assertArrayEquals(pdf, message.contents().get("file"));
            String manifest = message.text(MANIFEST);
            assertTrue(manifest.contains("\"kind\":\"" + kind + "\",\"size\":" + pdf.length + ",\"sha-256\":\""
                    + sha256(pdf) + "\",\"last-modified\":\"Mon, 07 Dec 2026 10:00:00 GMT\",\"etag\":\"\\\"v1\\\"\""),
                    manifest);
            // the item is written anew: it has none of them
            assertEquals(1, manifest.split("\"sha-256\"", -1).length - 1, manifest);
            assertFalse(manifest.contains("\"content-encoding\":"), manifest);
        }
    }

    @ParameterizedTest
    @CsvSource({XLSX, "application/octet-stream"})
    @Timeout(60)
    void thatAWorkbookIsStoredAsItIsWithItsKind(String contentType) throws Exception {
        byte[] workbook = xlsx();
        try (EngineCase engineCase = EngineCase.of(testServer)) {
            listAndFile(engineCase, contentType, workbook);
            Ending ending = engineCase.run(STORE);

            assertEquals(WorkerStatus.COMPLETED, ending.status(), ending.causes()::toString);
            Message message = engineCase.messages(TOPIC).getFirst();
            assertArrayEquals(workbook, message.contents().get("file"));
            assertTrue(message.text(MANIFEST).contains("\"kind\":\"xlsx\""), message.text(MANIFEST));
        }
    }

    // the document of a coded answer is stored decoded, and the manifest says how it came
    @ParameterizedTest
    @CsvSource({"gzip", "deflate", "x-gzip"})
    @Timeout(60)
    void thatACodedBodyIsDecoded(String coding) throws Exception {
        byte[] text = utf8("a line\n".repeat(20_000));
        byte[] wire = coding.equals("deflate") ? deflate(text) : gzip(text);
        try (EngineCase engineCase = EngineCase.of(testServer)) {
            listAndFile(engineCase, "text/plain", wire);
            engineCase.source().answerHeaders(request -> request.path().endsWith("/items") ? Map.of()
                    : Map.of(ENCODING, coding));
            Ending ending = engineCase.run(STORE);

            assertEquals(WorkerStatus.COMPLETED, ending.status(), ending.causes()::toString);
            Message message = engineCase.messages(TOPIC).getFirst();
            assertArrayEquals(text, message.contents().get("file"));
            String manifest = message.text(MANIFEST);
            assertTrue(manifest.contains("\"kind\":\"text\",\"size\":" + text.length + ",\"sha-256\":\"" + sha256(text)
                    + "\",\"content-encoding\":\"" + coding + "\""), manifest);
        }
    }

    @ParameterizedTest
    @CsvSource({"gzip", "deflate"})
    @Timeout(60)
    void thatACodedBodyIsQueriedDecoded(String coding) throws Exception {
        byte[] json = utf8("{\"items\": [{\"id\": \"1\"}]}");
        try (EngineCase engineCase = EngineCase.of(testServer)) {
            answer(engineCase, "application/json", coding.equals("gzip") ? gzip(json) : deflate(json));
            engineCase.source().answerHeaders(request -> Map.of(ENCODING, coding));
            Ending ending = engineCase.run(SPLIT);

            assertEquals(WorkerStatus.COMPLETED, ending.status(), ending.causes()::toString);
            assertEquals(List.of("1"), engineCase.positions(TOPIC));
            assertEquals("gzip, deflate", engineCase.source().requests().getFirst().header("Accept-Encoding"));
        }
    }

    // a gzip file is content: it is stored as it is
    @Test
    @Timeout(60)
    void thatAGzipFileIsStoredAsItIs() throws Exception {
        byte[] file = gzip(utf8("content"));
        try (EngineCase engineCase = EngineCase.of(testServer)) {
            listAndFile(engineCase, "application/gzip", file);
            Ending ending = engineCase.run(STORE);

            assertEquals(WorkerStatus.COMPLETED, ending.status(), ending.causes()::toString);
            Message message = engineCase.messages(TOPIC).getFirst();
            assertArrayEquals(file, message.contents().get("file"));
            assertTrue(message.text(MANIFEST).contains("\"kind\":\"gzip\""), message.text(MANIFEST));
        }
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "application/pdf | items jq '.items[]' key jq '.id' { store item } | pdf",
            "application/octet-stream | items jq '.items[]' key jq '.id' { store item } | pdf",
            "image/png | items jq '.items[]' key jq '.id' { store item } | png",
            "application/pdf | each jq '.items[]' { call next(text = jq '.id') } | pdf",
            "application/pdf | accept 200 when jq '.ok' is \"true\"\\n call next(text = 1) | pdf",
            "application/pdf | call next(text = body) | pdf",
            "application/pdf | items json-items key jq '.id' { store item } | pdf"})
    @Timeout(60)
    void thatAQueryOfABinaryDocumentIsRefused(String contentType, String steps, String kind) throws Exception {
        try (EngineCase engineCase = EngineCase.of(testServer)) {
            answer(engineCase, contentType, utf8("%PDF-1.7\n{\"items\": [{\"id\": \"secret-content\"}]}"));
            String written = steps.replace("\\n", "\n").replace("{ ", "{\n").replace(" }", "\n}");
            String next = written.contains("call next") ? """
                    get next(text) "https://source.test/next" {
                    }
                    """ : "";
            Ending ending = engineCase.run("""
                    specification documents "documents" {
                      uses api 1, jq 1
                      topic "documents"

                      get list "https://source.test/items" {
                        %s
                      }

                      %s
                    }
                    """.formatted(written, next));

            assertEquals(WorkerStatus.FAILED, ending.status());
            String causes = ending.causes().toString();
            assertTrue(causes.contains("query.binary-document: A query does not read a binary document, and this one is "
                    + kind), causes);
            assertFalse(causes.contains("secret-content"), causes);
            assertEquals(List.of(), engineCase.positions(TOPIC));
        }
    }

    // a dry run reads the kind of the saved response as a run does, and takes its body as decoded already
    @Test
    void thatADryRunRefusesAQueryOfABinaryDocumentAndDecodesNothing() {
        DryRun.Result binary = DryRun.run(TextModels.read(SPLIT), "list", new DryRun.SavedResponse(200,
                Map.of("Content-Type", List.of("application/pdf")), utf8("%PDF-1.7")), Map.of(), Map.of(), Map.of());
        DryRun.Result decoded = DryRun.run(TextModels.read(SPLIT), "list", new DryRun.SavedResponse(200,
                Map.of("Content-Encoding", List.of("br")), utf8("{\"items\": [{\"id\": \"1\"}]}")), Map.of(), Map.of(),
                Map.of());

        assertTrue(binary.failure().contains("query.binary-document"), binary.failure());
        assertNull(decoded.failure(), decoded.failure());
        assertEquals(1, decoded.items().size());
    }

    // ---- the most of a body ----

    // a body whose first bytes are the test's own, so a temporary file that holds it is found
    static byte[] marked(int length) {
        byte[] body = new byte[length];
        Arrays.fill(body, (byte) ' ');
        byte[] marker = utf8("[{\"id\": \"" + UUID.randomUUID() + "\"}");
        System.arraycopy(marker, 0, body, 0, marker.length);
        body[length - 1] = ']';
        return body;
    }

    static void assertNoFileHolds(Set<Path> before, byte[] body) throws IOException {
        byte[] marker = Arrays.copyOf(body, 40);
        for (Path file : LeftBehindFiles.snapshot()) {
            if (before.contains(file) || !Files.isRegularFile(file) || !file.getFileName().toString().endsWith(".tmp")) {
                continue;
            }
            try (var in = Files.newInputStream(file)) {
                assertFalse(Arrays.equals(marker, in.readNBytes(marker.length)), "a temporary file is left: " + file);
            } catch (java.nio.file.NoSuchFileException _) {
                // another run's file, gone since it was listed
            }
        }
    }

    private void assertTooLarge(EngineCase engineCase, String specification, String setting) throws Exception {
        Ending ending = engineCase.run(specification);

        assertEquals(WorkerStatus.FAILED, ending.status());
        String causes = ending.causes().toString();
        assertTrue(causes.contains("response.too-large: The answer from https://source.test is larger than the "), causes);
        assertTrue(causes.contains("(" + setting + ")"), causes);
        assertEquals(1, engineCase.source().requests().size(), "not tried again");
        assertEquals(List.of(), engineCase.positions(TOPIC));
    }

    // the wire body: as it is, coded, or a gzip file; the first two are small on the wire when coded
    @ParameterizedTest
    @CsvSource({"plain", "coded", "gzip-file"})
    @Timeout(60)
    void thatABodyOverTheMostFails(String how) throws Exception {
        byte[] body = marked(how.equals("plain") ? 100_001 : 4_000_000);
        byte[] wire = how.equals("plain") ? body : gzip(body);
        try (EngineCase engineCase = EngineCase.of(testServer)) {
            engineCase.configure("data.collector.http.max-body-bytes", "100000");
            answer(engineCase, how.equals("gzip-file") ? "application/gzip" : "application/json", wire);
            if (how.equals("coded")) {
                engineCase.source().answerHeaders(request -> Map.of(ENCODING, "gzip"));
            }
            if (how.equals("gzip-file")) {
                // a gzip file that is not read as a stream is content, and small
                assertTrue(wire.length < 100_000);
                Ending ending = engineCase.run(SPLIT);
                assertTrue(ending.causes().toString().contains("query.binary-document"), ending.causes()::toString);
                return;
            }
            assertTooLarge(engineCase, SPLIT, "data.collector.http.max-body-bytes");
        }
    }

    @ParameterizedTest
    @CsvSource({"plain", "coded", "gzip-file"})
    @Timeout(60)
    void thatAStreamOverTheMostFailsAndLeavesNoFile(String how) throws Exception {
        byte[] body = marked(how.equals("plain") ? 100_001 : 4_000_000);
        byte[] wire = how.equals("plain") ? body : gzip(body);
        Set<Path> before = LeftBehindFiles.snapshot();
        try (EngineCase engineCase = EngineCase.of(testServer)) {
            engineCase.configure("data.collector.http.max-stream-bytes", "100000");
            answer(engineCase, how.equals("gzip-file") ? "application/gzip" : "application/json", wire);
            if (how.equals("coded")) {
                engineCase.source().answerHeaders(request -> Map.of(ENCODING, "gzip"));
            }
            assertTooLarge(engineCase, STREAM, "data.collector.http.max-stream-bytes");
        }
        assertNoFileHolds(before, body);
        assertNoFileHolds(before, wire);
    }

    // a stream is held to its own most, not to the most of a body in memory
    @Test
    @Timeout(60)
    void thatAStreamMayBeLargerThanABodyInMemory() throws Exception {
        byte[] body = marked(300_000);
        try (EngineCase engineCase = EngineCase.of(testServer)) {
            engineCase.configure("data.collector.http.max-body-bytes", "1000");
            answer(engineCase, "application/gzip", gzip(body));
            Ending ending = engineCase.run(STREAM);

            assertEquals(WorkerStatus.COMPLETED, ending.status(), ending.causes()::toString);
            assertEquals(1, engineCase.positions(TOPIC).size());
        }
    }

    @Test
    @Timeout(60)
    void thatABodyOfTheMostIsRead() throws Exception {
        byte[] json = utf8("{\"items\": [{\"id\": \"1\"}]}");
        try (EngineCase engineCase = EngineCase.of(testServer)) {
            engineCase.configure("data.collector.http.max-body-bytes", String.valueOf(json.length));
            answer(engineCase, "application/json", json);
            Ending ending = engineCase.run(SPLIT);

            assertEquals(WorkerStatus.COMPLETED, ending.status(), ending.causes()::toString);
        }
    }

    @Test
    @Timeout(60)
    void thatTheAnswerToALoginHasAtMostOneMebibyte() throws Exception {
        try (EngineCase engineCase = EngineCase.of(testServer)) {
            answer(engineCase, "application/json",
                    utf8("{\"access_token\": \"t\", \"padding\": \"" + "x".repeat(1 << 20) + "\"}"));
            Ending ending = engineCase.run("""
                    specification documents "documents" {
                      uses api 1, auth 1, jq 1
                      topic "documents"
                      source "https://source.test" {}

                      auth api {
                        post "/token" {
                          next token = jq '.access_token'
                        }
                        header X-Session = "${token}"
                      }

                      get list "/items" {
                        auth api
                        items jq '.items[]' key jq '.id' {
                          store item
                        }
                      }
                    }
                    """);

            assertEquals(WorkerStatus.FAILED, ending.status());
            assertTrue(ending.causes().toString().contains("response.too-large: The answer from https://source.test is"
                    + " larger than the 1048576 bytes dc reads of it (the most of an answer to a login)"),
                    ending.causes()::toString);
            assertEquals(List.of("POST /token"), engineCase.source().lines());
        }
    }

    // ---- content codings dc did not ask for ----

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {"br", "compress", "gzip, gzip", "zstd"})
    @Timeout(60)
    void thatAnUnaskedCodingFails(String coding) throws Exception {
        try (EngineCase engineCase = EngineCase.of(testServer)) {
            answer(engineCase, "application/json", utf8("{\"items\": [{\"id\": \"1\"}]}"));
            engineCase.source().answerHeaders(request -> Map.of(ENCODING, coding));
            Ending ending = engineCase.run(SPLIT);

            assertEquals(WorkerStatus.FAILED, ending.status());
            assertTrue(ending.causes().toString().contains("response.coding: The answer from https://source.test"),
                    ending.causes()::toString);
            assertEquals(1, engineCase.source().requests().size(), "not tried again");
        }
    }

    // a body that ends before its coding does is a failed attempt, tried again
    @Test
    @Timeout(60)
    void thatACutCodingIsTriedAgain() throws Exception {
        byte[] whole = gzip(utf8("{\"items\": [{\"id\": \"1\"}]}"));
        try (EngineCase engineCase = EngineCase.of(testServer)) {
            engineCase.source().script(request -> new Answer(200, "application/json",
                    request.repeat() == 0 ? Arrays.copyOf(whole, whole.length - 6) : whole, Duration.ZERO));
            engineCase.source().answerHeaders(request -> Map.of(ENCODING, "gzip"));
            Ending ending = engineCase.run(SPLIT);

            assertEquals(WorkerStatus.COMPLETED, ending.status(), ending.causes()::toString);
            assertEquals(2, engineCase.source().requests().size());
        }
    }

    // an answer without a body is empty whatever coding it names; a redirect's is
    @Test
    @Timeout(60)
    void thatAnEmptyBodyNeedsNoDecoding() throws Exception {
        try (EngineCase engineCase = EngineCase.of(testServer)) {
            engineCase.source().script(request -> request.path().equals("/items")
                    ? new Answer(302, null, new byte[0], Duration.ZERO)
                    : Answer.json("{\"items\": [{\"id\": \"1\"}]}"));
            engineCase.source().answerHeaders(request -> request.path().equals("/items")
                    ? Map.of(ENCODING, "br", "Location", "/moved") : Map.of());
            Ending ending = engineCase.run(SPLIT);

            assertEquals(WorkerStatus.COMPLETED, ending.status(), ending.causes()::toString);
        }
    }

    // the text's own Accept-Encoding takes the place of dc's
    @Test
    @Timeout(60)
    void thatATextsAcceptEncodingTakesThePlaceOfDcs() throws Exception {
        try (EngineCase engineCase = EngineCase.of(testServer)) {
            answer(engineCase, "application/json", utf8("{\"items\": [{\"id\": \"1\"}]}"));
            Ending ending = engineCase.run(SPLIT.replace("items\" {", "items\" {\n    header Accept-Encoding = \"identity\""));

            assertEquals(WorkerStatus.COMPLETED, ending.status(), ending.causes()::toString);
            assertEquals("identity", engineCase.source().requests().getFirst().header("Accept-Encoding"));
        }
    }

    // blocked when body under is measured on the decoded body, not on what came over the wire
    @Test
    @Timeout(60)
    void thatABlockPagesSizeIsMeasuredDecoded() throws Exception {
        byte[] json = utf8("{\"items\": [{\"id\": \"1\"}], \"padding\": \"" + "x".repeat(4096) + "\"}");
        try (EngineCase engineCase = EngineCase.of(testServer)) {
            answer(engineCase, "application/json", gzip(json));
            engineCase.source().answerHeaders(request -> Map.of(ENCODING, "gzip"));
            Ending ending = engineCase.run(SPLIT
                    .replace("topic \"documents\"", """
                            topic "documents"
                              source "https://source.test" {
                                limits {
                                  blocked when body under 2 KB
                                }
                              }"""));

            assertEquals(WorkerStatus.COMPLETED, ending.status(), ending.causes()::toString);
        }
    }
}
