package io.descoped.dc.dsl;

import io.descoped.dc.dsl.language.SpecCodes;
import io.descoped.dc.dsl.language.SyntaxCodes;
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
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The mistakes, with their exact messages and positions: every {@code src/test/resources/diagnostics/<name>.dc} gives
 * the diagnostics of {@code <name>.txt}, one per line, {@code line:column [start-end] code: message}. The files are
 * the ten mistakes of the parser trial ({@code trial-*}), each lexical mistake ({@code lex-*}), the mistakes of the
 * uses line and of a word of a feature it does not name ({@code spec-*}), the places a reader is likely to get wrong
 * at each level ({@code file-*}, {@code header-*}, {@code identity-*}, {@code auth-*}, {@code crawl-*},
 * {@code function-*}, {@code request-*}, {@code feed-*}, {@code step-*}), the rules a block holds of its lines: a line it must have, a
 * line that stands once and lines that do not stand together ({@code block-*}), and every word kept for later
 * ({@code later-words}), which elsewhere are names ({@code later-words-as-names}, no mistake).
 */
class DiagnosticsTest {

    /**
     * The codes of conformance the parser gives in the built-in language, about the text and the versions of its
     * domains; a word of a later minor needs a feature of a later minor, which {@code VersionsTest} makes.
     */
    private static final List<String> SPEC_CODES = List.of(SpecCodes.MISSING_USES, SpecCodes.DUPLICATE_FEATURE,
            SpecCodes.CORE_NAMED, SpecCodes.NOT_IN_USES, SpecCodes.UNKNOWN_VERSION);

    static List<Path> mistakes() {
        return Texts.files(Texts.DIAGNOSTICS, ".dc");
    }

    @TestFactory
    Stream<DynamicTest> everyMistakeGivesItsGoldenDiagnostics() {
        return mistakes().stream().map(file -> DynamicTest.dynamicTest(Texts.name(file), () -> {
            ParseResult result = SpecificationParser.parse(file.getFileName().toString(), Texts.read(file));
            String expected = Texts.diagnostics(result);
            Texts.assertGolden(expected.isEmpty() ? expected : expected + "\n",
                    Texts.DIAGNOSTICS.resolve(Texts.name(file) + ".txt"));
        }));
    }

    @TestFactory
    Stream<DynamicTest> everyDiagnosticHasACodeTheFileAndASpanInTheText() {
        return mistakes().stream().map(file -> DynamicTest.dynamicTest(Texts.name(file), () -> {
            String name = file.getFileName().toString();
            String text = Texts.read(file);
            for (SyntaxDiagnostic diagnostic : SpecificationParser.parse(name, text).diagnostics()) {
                assertTrue(SyntaxCodes.ALL.contains(diagnostic.code()) || SPEC_CODES.contains(diagnostic.code()),
                        diagnostic.code());
                assertEquals(name, diagnostic.file());
                assertTrue(diagnostic.span().start() <= diagnostic.span().end());
                assertTrue(diagnostic.span().end() <= text.length());
                assertEquals(diagnostic.span().line(), lineOf(text, diagnostic.span().start()));
            }
        }));
    }

    @Test
    void aDiagnosticPrintsAsFileLineColumnCodeAndMessage() {
        SyntaxDiagnostic diagnostic = SpecificationParser.parse("empty.dc", "").diagnostics().getFirst();
        assertEquals("empty.dc:1:1 syntax.expected: expected 'specification' at the start of the file, found the end"
                + " of the file", diagnostic.toString());
    }

    @Test
    void theMistakesCoverEveryCodeButTheLimits() {
        Set<String> codes = new TreeSet<>();
        for (Path file : mistakes()) {
            SpecificationParser.parse("test.dc", Texts.read(file)).diagnostics()
                    .forEach(diagnostic -> codes.add(diagnostic.code()));
        }
        Set<String> expected = new TreeSet<>(SyntaxCodes.ALL);
        expected.remove(SyntaxCodes.TOO_DEEP);
        expected.remove(SyntaxCodes.TOO_MANY_MISTAKES);
        expected.addAll(SPEC_CODES);
        assertEquals(expected, codes);
    }

    @Test
    void eachWordKeptForLaterIsRefusedOnce() {
        ParseResult result = SpecificationParser.parse("test.dc", Texts.read(Texts.DIAGNOSTICS.resolve("later-words.dc")));
        List<String> words = result.diagnostics().stream()
                .filter(diagnostic -> diagnostic.code().equals(SyntaxCodes.NOT_YET_SUPPORTED))
                .map(diagnostic -> diagnostic.message().substring(1, diagnostic.message().indexOf('\'', 1)))
                .sorted().toList();
        assertEquals(List.of("backoff", "delay", "else", "fragment", "if", "poll", "use"), words);
        assertEquals(words.size(), result.diagnostics().size(), () -> Texts.diagnostics(result));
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
