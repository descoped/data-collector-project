package io.descoped.dc.api;

import io.descoped.dc.api.node.builder.SpecificationBuilder;
import io.descoped.dc.api.node.builder.XmlTokenBuilder;
import io.descoped.dc.api.security.Masking;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestFactory;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static io.descoped.dc.api.Builders.addContent;
import static io.descoped.dc.api.Builders.body;
import static io.descoped.dc.api.Builders.bodyContains;
import static io.descoped.dc.api.Builders.bodyPublisher;
import static io.descoped.dc.api.Builders.claims;
import static io.descoped.dc.api.Builders.console;
import static io.descoped.dc.api.Builders.context;
import static io.descoped.dc.api.Builders.delete;
import static io.descoped.dc.api.Builders.eval;
import static io.descoped.dc.api.Builders.execute;
import static io.descoped.dc.api.Builders.forEach;
import static io.descoped.dc.api.Builders.get;
import static io.descoped.dc.api.Builders.headerClaims;
import static io.descoped.dc.api.Builders.jqpath;
import static io.descoped.dc.api.Builders.jsonToken;
import static io.descoped.dc.api.Builders.jwt;
import static io.descoped.dc.api.Builders.jwtToken;
import static io.descoped.dc.api.Builders.nextPage;
import static io.descoped.dc.api.Builders.paginate;
import static io.descoped.dc.api.Builders.parallel;
import static io.descoped.dc.api.Builders.post;
import static io.descoped.dc.api.Builders.process;
import static io.descoped.dc.api.Builders.publish;
import static io.descoped.dc.api.Builders.put;
import static io.descoped.dc.api.Builders.regex;
import static io.descoped.dc.api.Builders.security;
import static io.descoped.dc.api.Builders.sequence;
import static io.descoped.dc.api.Builders.status;
import static io.descoped.dc.api.Builders.statusCode;
import static io.descoped.dc.api.Builders.whenExpressionIsTrue;
import static io.descoped.dc.api.Builders.xpath;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

/**
 * The canonical model dump ({@link ModelDump}) of every example document and of a specification built in Java that
 * holds what the examples do not, each against a golden file in {@code src/test/resources/model}. A missing golden
 * file is written and the test fails once, so a new file is read before it is committed; run with
 * {@code -Dgolden.update=true} to rewrite the golden files after a deliberate change, and read their diff.
 */
public class ModelDumpTest {

    private static final String UPDATE_PROPERTY = "golden.update";
    private static final Path GOLDEN = Path.of("src/test/resources/model");
    private static final Pattern NODE_LINE = Pattern.compile(" *([A-Z][A-Za-z]*)");

    // every node interface that has a handler in core or is a configuration, the root, and a multipart body's part
    private static final Set<String> KINDS = new TreeSet<>(List.of(
            "Specification", "FlowContext", "Security", "JwtIdentity",
            "Paginate", "Get", "Post", "Put", "Delete",
            "Execute", "Sequence", "NextPage", "Parallel", "ForEach", "Process", "Console", "AddContent", "Publish",
            "WhenVariableIsNull", "WhenExpressionIsTrue",
            "HttpStatusValidation", "HttpStatusRetryWhile", "BodyContains",
            "BodyPublisher", "BodyPart", "StringBodyPublisherProducer", "JwtTokenBodyPublisherProducer",
            "Body", "Eval", "XPath", "JqPath", "RegEx", "JsonToken", "XmlToken"));

    @TestFactory
    Stream<DynamicTest> everyExampleDumpsAsItsGoldenFile() throws IOException {
        return ExampleSpecificationsTest.documents().stream()
                .map(document -> DynamicTest.dynamicTest(ExampleSpecificationsTest.name(document),
                        () -> assertGolden(dump(document), GOLDEN.resolve(goldenName(document)))));
    }

    @Test
    void theHandBuiltSpecificationDumpsAsItsGoldenFile() {
        assertGolden(ModelDump.dump(handBuilt().end()), GOLDEN.resolve("hand-built.txt"));
    }

    @Test
    void theDumpsHoldEveryNodeKind() throws IOException {
        Set<String> seen = new TreeSet<>();
        for (Path document : ExampleSpecificationsTest.documents()) {
            seen.addAll(kinds(dump(document)));
        }
        seen.addAll(kinds(ModelDump.dump(handBuilt().end())));
        assertEquals(KINDS, seen);
    }

    @Test
    void aDocumentReadTwentyTimesDumpsTheSameWithItsInputVariablesInOrder() throws IOException {
        Path document = ExampleSpecificationsTest.documents().stream()
                .filter(path -> path.getFileName().toString().equals("enhetsregisteret-updates-spec.json"))
                .findFirst().orElseThrow();
        String first = dump(document);
        for (int i = 1; i < 20; i++) {
            assertEquals(first, dump(document), "read " + (i + 1));
        }
        assertEquals(List.of("\"fromStartPosition\"", "\"nextPosition\""), inputVariables(first, "loop-pages-until-done"));
    }

    @TestFactory
    Stream<DynamicTest> everyExampleDumpsTheSameAfterARoundTrip() throws IOException {
        return ExampleSpecificationsTest.documents().stream()
                .map(document -> DynamicTest.dynamicTest(ExampleSpecificationsTest.name(document), () -> {
                    String serialized = Specification.deserialize(Files.readString(document)).serialize();
                    assertEquals(dump(document), ModelDump.dump(Specification.deserialize(serialized).end()));
                }));
    }

    // pins a defect: JSON holds a binary form part as base64 text, and the reader takes that text for the part's value
    @Test
    void theHandBuiltSpecificationDumpsTheSameAfterARoundTripButForItsBinaryPart() {
        String serialized = handBuilt().serialize();
        String expected = ModelDump.dump(handBuilt().end()).replace("value bytes \"AAEC/w==\"", "value \"AAEC/w==\"");
        assertEquals(expected, ModelDump.dump(Specification.deserialize(serialized).end()));
    }

    @Test
    void textIsQuotedAndEscaped() {
        String dump = ModelDump.dump(handBuilt().end());
        assertTrue(dump.contains("\"text\" \"a \\\"quoted\\\" \\\\ text\\nwith a line break\\tand a tab\"\n"), dump);
        assertTrue(dump.contains("\"nothing\" null\n"), dump);
    }

    // a specification that holds every node kind and property the example documents do not use
    public static SpecificationBuilder handBuilt() {
        return Specification.start("hand-built", "Every node kind and property the examples leave out", "loop")
                .configure(context()
                        .topic("hand-built")
                        .header("accept", "application/json")
                        .header("accept", "text/plain")
                        .variable("baseURL", "http://localhost/api")
                        .variable("text", "a \"quoted\" \\ text\nwith a line break\tand a tab")
                        .variable("number", 7)
                        .variable("flag", true)
                        .variable("nothing", null)
                        .globalState("zeta", "the last key")
                        .globalState("alpha", "the first key"))
                .configure(security()
                        .sslBundleName("bundle")
                        .identity(jwt("identity",
                                headerClaims().alg("RS256").x509CertChain("bundle"),
                                claims().issuer("issuer").audience("audience").timeToLiveInSeconds("30").claim("scope", "read"))))
                .function(paginate("loop")
                        .variable("fromPosition", "${nextPosition}")
                        .variable("pageSize", "10")
                        .iterate(execute("upload").requiredInput("fromPosition"))
                        .prefetchThreshold(2)
                        .until(whenExpressionIsTrue("${nextPosition == null}")))
                .function(post("upload")
                        .url("${baseURL}/upload?from=${fromPosition}")
                        .header("X-Trace", "one")
                        .header("X-Trace", "two")
                        .data(bodyPublisher()
                                .textPart("field", "value")
                                .formPart("file", "file.txt", "text content")
                                .formPart("binary", "file.bin", new byte[]{0, 1, 2, (byte) 255}))
                        .validate(status()
                                .success(200, bodyContains(jqpath(".status"), "ok"))
                                .successRange(201, 202)
                                .fail(400, 500))
                        .pipe(console())
                        .pipe(nextPage().output("nextPosition", eval(body(), "document", "${document.length()}")))
                        .pipe(forEach(jsonToken())
                                .pipe(addContent("${position}", "entry")
                                        .storeState("count", 1)
                                        .storeState("last", false)
                                        .storeState("label", "text"))
                                .pipe(publish("${position}")))
                        .pipe(process("named-processor").output("first").output("second"))
                        .pipe(execute("update")
                                .requiredInput("position")
                                .inputVariable("plain", eval("${position}"))
                                .inputVariable("matched", regex(xpath("/a/b[@id = $id]").bind("id", "position"), "[0-9]+")))
                        .returnVariables("nextPosition"))
                .function(put("update")
                        .url("${baseURL}/update/${position}")
                        .header("If-Match", "*")
                        .data(bodyPublisher().plainText("updated ${position}"))
                        .validate(status().success(200))
                        .pipe(sequence(new XmlTokenBuilder()).expected(xpath("/entry/id")))
                        .pipe(parallel(new XmlTokenBuilder())
                                .variable("id", xpath("/entry/id"))
                                .pipe(execute("remove")))
                        .returnVariables("position"))
                .function(delete("remove")
                        .url("${baseURL}/remove/${id}")
                        .header("X-Reason", "done")
                        .validate(status().success(204)))
                .function(post("token")
                        .url("${baseURL}/token")
                        .data(bodyPublisher().urlEncoded(jwtToken()
                                .identityId("identity")
                                .bindTo("JWT_GRANT")
                                .token("grant_type=urn:ietf:params:oauth:grant-type:jwt-bearer&assertion=${JWT_GRANT}")))
                        .pipe(execute("retry")))
                .function(get("retry")
                        .url("${baseURL}/retry")
                        .retryWhile(statusCode().is(404, TimeUnit.SECONDS, 5))
                        .validate(status().success(200)));
    }

    private static String dump(Path document) throws IOException {
        return ModelDump.dump(Specification.deserialize(Files.readString(document)).end());
    }

    private static String goldenName(Path document) {
        String fileName = document.getFileName().toString();
        return fileName.substring(0, fileName.length() - ".json".length()) + ".txt";
    }

    private static Set<String> kinds(String dump) {
        Set<String> kinds = new TreeSet<>();
        for (String line : dump.split("\n")) {
            var matcher = NODE_LINE.matcher(line);
            if (matcher.matches()) {
                kinds.add(matcher.group(1));
            }
        }
        return kinds;
    }

    // the input variable names of the Execute of a function, in the order the dump prints them
    private static List<String> inputVariables(String dump, String executeId) {
        String[] lines = dump.split("\n");
        for (int i = 0; i < lines.length; i++) {
            if (lines[i].strip().equals("executeId \"" + executeId + "\"")) {
                int depth = indent(lines[i]);
                int j = i + 1;
                while (j < lines.length && indent(lines[j]) == depth && !lines[j].strip().equals("inputVariables")) {
                    j++;
                }
                List<String> names = new ArrayList<>();
                for (j++; j < lines.length && indent(lines[j]) > depth; j++) {
                    if (indent(lines[j]) == depth + 2) {
                        names.add(lines[j].strip());
                    }
                }
                return names;
            }
        }
        return fail("no Execute of " + executeId + " in\n" + dump);
    }

    private static int indent(String line) {
        return line.length() - line.stripLeading().length();
    }

    private static void assertGolden(String actual, Path goldenFile) {
        try {
            boolean exists = Files.exists(goldenFile);
            if (Boolean.getBoolean(UPDATE_PROPERTY) || !exists) {
                Files.createDirectories(goldenFile.toAbsolutePath().getParent());
                Files.writeString(goldenFile, actual, StandardCharsets.UTF_8);
                if (!exists) {
                    fail("Wrote the new golden file " + goldenFile + "; check it and run again");
                }
                return;
            }
            assertEquals(Files.readString(goldenFile, StandardCharsets.UTF_8), actual, "the model differs from " + goldenFile);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    // the dump for a log: a value is masked when its name is secret; the canonical dump prints what is written
    @Test
    void theDumpForALogMasksTheValuesOfSecretNames() {
        Specification specification = Specification.start("masked", "secret names", "list")
                .configure(context()
                        .topic("masked")
                        .header("Authorization", "Bearer written-in-the-specification")
                        .header("accept", "application/json")
                        .variable("accessToken", "written-token")
                        .variable("pageSize", "20"))
                .function(get("list").url("http://localhost/api/list?size=${pageSize}&api_key=written-key"))
                .end();

        String canonical = ModelDump.dump(specification);
        assertTrue(canonical.contains("written-in-the-specification") && canonical.contains("written-token")
                && canonical.contains("api_key=written-key"), canonical);

        String masked = ModelDump.dump(specification, Masking.defaults());
        assertFalse(masked.contains("written-in-the-specification") || masked.contains("written-token")
                || masked.contains("written-key"), masked);
        assertTrue(masked.contains("\"Authorization\" \"" + Masking.MASK + "\""), masked);
        assertTrue(masked.contains("\"accessToken\" \"" + Masking.MASK + "\""), masked);
        assertTrue(masked.contains("?size=${pageSize}&api_key=" + Masking.MASK), masked);
        assertTrue(masked.contains("\"accept\" [\"application/json\"]") && masked.contains("\"pageSize\" \"20\""), masked);
    }
}
