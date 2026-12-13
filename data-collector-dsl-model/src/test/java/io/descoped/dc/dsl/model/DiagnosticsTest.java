package io.descoped.dc.dsl.model;

import io.descoped.dc.api.plan.AuthCodes;
import io.descoped.dc.api.plan.Diagnostic;
import io.descoped.dc.dsl.ParseResult;
import io.descoped.dc.dsl.SpecificationParser;
import io.descoped.dc.dsl.syntax.SyntaxDiagnostic;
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
 * {@code model.<code>}, or the code itself when the name has a dot ({@code auth.duplicate-claim}, a code of the
 * feature auth that the reading gives). And the parser's mistakes come through as they are.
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
            assertNull(result.places());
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
                assertEquals(code(Texts.name(file)), diagnostic.code());
                assertTrue(diagnostic.isError());
                assertNull(diagnostic.address());
                assertNull(diagnostic.field());
                assertEquals(name, diagnostic.place().file());
                assertTrue(diagnostic.range().start() < diagnostic.range().end());
                assertTrue(diagnostic.range().end() <= text.length());
                assertEquals(diagnostic.place().line(), lineOf(text, diagnostic.range().start()));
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
        Set<String> expected = new TreeSet<>(ModelCodes.ALL);
        expected.addAll(List.of(AuthCodes.MISSING_LINE, AuthCodes.CLIENT_PROOF, AuthCodes.DUPLICATE_CLAIM));
        assertEquals(expected, codes);
    }

    // the code of a file of diagnostics: model. and its name, or its name when that has a dot
    private static String code(String name) {
        return name.contains(".") ? name : PREFIX + name;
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
                    String text = Texts.read(Texts.SYNTAX_DIAGNOSTICS.resolve(name + ".dc"));
                    ParseResult parsed = SpecificationParser.parse(name, text);
                    ReadResult read = SpecificationReader.read(name, text);
                    assertNull(read.specification());
                    assertNull(read.places());
                    assertEquals(parsed.diagnostics().size(), read.diagnostics().size());
                    for (int i = 0; i < parsed.diagnostics().size(); i++) {
                        assertSame(parsed.diagnostics().get(i), read.diagnostics().get(i));
                    }
                }));
    }

    @TestFactory
    Stream<DynamicTest> anEscapedPlaceholderBeforeABraceIsAnErrorAndNeverAThrow() {
        return Stream.of(
                new String[] {"header X = \"a \\${{ b }}\"", "model.escaped-placeholder"},
                new String[] {"header X = \"a \\${{b\"", "model.escaped-placeholder"},
                new String[] {"header X = f.g('${{x')", "model.not-plain-text"}).map(line ->
                DynamicTest.dynamicTest(line[0], () -> {
                    ReadResult result = SpecificationReader.read(TEST_FILE, """
                            specification S "s" {
                              uses api 1, f 1
                              topic "t"
                              source "https://example.org" {
                                %s
                              }
                              get page "https://example.org/a" {
                                store a
                              }
                            }
                            """.formatted(line[0]));
                    assertNull(result.specification());
                    assertEquals(List.of(line[1]), result.diagnostics().stream().map(Diagnostic::code).toList());
                }));
    }

    @Test
    void aParameterWithAnEscapedPlaceholderBeforeABraceIsAnErrorAndNeverAThrow() {
        ReadResult result = SpecificationReader.read(TEST_FILE, """
                specification S "s" {
                  uses api 1
                  topic "t"
                  parameter p = "\\${{"
                  get page "https://example.org/a" {
                    store a
                  }
                }
                """);
        assertNull(result.specification());
        assertEquals(List.of("model.escaped-placeholder"),
                result.diagnostics().stream().map(Diagnostic::code).toList());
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
        assertEquals(new Diagnostic.Place(syntax.file(), syntax.span().line(), syntax.span().column()),
                diagnostic.place());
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
