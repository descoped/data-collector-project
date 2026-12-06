package io.descoped.dc.dsl.model;

import io.descoped.dc.api.plan.Diagnostic;
import io.descoped.dc.dsl.ParseResult;
import io.descoped.dc.dsl.SpecificationParser;
import io.descoped.dc.dsl.SyntaxDiagnostic;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestFactory;

import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * What the model cannot hold, with the exact codes, messages and places: every
 * {@code src/test/resources/diagnostics/<code>.dc} parses without a mistake and gives the diagnostics of
 * {@code <code>.txt}, one per line, {@code line:column [start-end] code: message}, all with the code
 * {@code model.<code>}. And the parser's mistakes come through as they are.
 */
class DiagnosticsTest {

    private static final Path DIAGNOSTICS = Texts.RESOURCES.resolve("diagnostics");
    private static final String PREFIX = "model.";
    private static final String TEST_FILE = "test.dc";

    static List<Path> texts() {
        return Texts.files(DIAGNOSTICS, ".dc");
    }

    @TestFactory
    Stream<DynamicTest> everyTextGivesItsGoldenDiagnostics() {
        return texts().stream().map(file -> DynamicTest.dynamicTest(Texts.name(file), () -> {
            String text = Texts.read(file);
            assertFalse(SpecificationParser.parse(TEST_FILE, text).hasErrors(), "the text has a syntax mistake");
            ReadResult result = SpecificationReader.read(file.getFileName().toString(), text);
            assertNull(result.specification());
            assertNull(result.sourceMap());
            assertTrue(result.hasErrors());
            Texts.assertGolden(Texts.diagnostics(result.diagnostics()) + "\n",
                    DIAGNOSTICS.resolve(Texts.name(file) + ".txt"));
        }));
    }

    @TestFactory
    Stream<DynamicTest> everyDiagnosticOfATextHasItsCodeTheFileAndAPlaceInTheText() {
        return texts().stream().map(file -> DynamicTest.dynamicTest(Texts.name(file), () -> {
            String name = file.getFileName().toString();
            String text = Texts.read(file);
            for (Diagnostic diagnostic : SpecificationReader.read(name, text).diagnostics()) {
                assertEquals(PREFIX + Texts.name(file), diagnostic.code());
                assertTrue(diagnostic.isError());
                assertNull(diagnostic.address());
                assertNull(diagnostic.field());
                assertEquals(name, diagnostic.origin().file());
                assertTrue(diagnostic.range().start() < diagnostic.range().end());
                assertTrue(diagnostic.range().end() <= text.length());
                assertEquals(diagnostic.origin().line(), lineOf(text, diagnostic.range().start()));
            }
        }));
    }

    @Test
    void theTextsCoverEveryCode() {
        Set<String> codes = new TreeSet<>();
        for (Path file : texts()) {
            SpecificationReader.read(TEST_FILE, Texts.read(file)).diagnostics()
                    .forEach(diagnostic -> codes.add(diagnostic.code()));
        }
        assertEquals(new TreeSet<>(ModelCodes.ALL), codes);
    }

    @Test
    void everyCodeHasThePrefixAndIsListedOnce() {
        assertEquals(ModelCodes.ALL.size(), new TreeSet<>(ModelCodes.ALL).size());
        ModelCodes.ALL.forEach(code -> assertTrue(code.startsWith(PREFIX), code));
    }

    @TestFactory
    Stream<DynamicTest> aSyntaxMistakeComesThroughWithTheParsersCodeMessageAndPlace() {
        return Stream.of("trial-01-missing-closing-brace", "trial-10-two-mistakes", "lex-unknown-escape",
                "request-misspelt-line", "file-no-function", "feed-out-of-order").map(name ->
                DynamicTest.dynamicTest(name, () -> {
                    String text = Texts.read(Texts.MISTAKES.resolve(name + ".dc"));
                    ParseResult parsed = SpecificationParser.parse(name, text);
                    ReadResult read = SpecificationReader.read(name, text);
                    assertNull(read.specification());
                    assertNull(read.sourceMap());
                    assertEquals(parsed.diagnostics().size(), read.diagnostics().size());
                    for (int i = 0; i < parsed.diagnostics().size(); i++) {
                        assertSame(parsed.diagnostics().get(i), read.diagnostics().get(i));
                    }
                }));
    }

    @Test
    void aTextWithASyntaxMistakeIsNotReadFurther() {
        ReadResult result = SpecificationReader.read(TEST_FILE, """
                specification S "s" {
                  uses api 1
                  topic "t"
                  parameter a = "1"
                  parameter a = "2"
                  get page "https://example.org" {
                    sotre a
                  }
                }
                """);
        assertEquals(List.of("syntax.expected"), result.diagnostics().stream().map(Diagnostic::code).toList());
    }

    private static void assertSame(SyntaxDiagnostic syntax, Diagnostic diagnostic) {
        assertEquals(syntax.code(), diagnostic.code());
        assertEquals(syntax.message(), diagnostic.message());
        assertEquals(new Diagnostic.Origin(syntax.file(), syntax.span().line(), syntax.span().column()),
                diagnostic.origin());
        assertEquals(new Diagnostic.Range(syntax.span().start(), syntax.span().end()), diagnostic.range());
        assertTrue(diagnostic.isError());
        assertNull(diagnostic.address());
    }

    private static int lineOf(String text, int offset) {
        int line = 1;
        for (int i = 0; i < offset; i++) {
            if (text.charAt(i) == '\n') {
                line++;
            }
        }
        return line;
    }
}
