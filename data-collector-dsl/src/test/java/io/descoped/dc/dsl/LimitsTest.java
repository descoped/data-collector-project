package io.descoped.dc.dsl;

import io.descoped.dc.dsl.api.Each;
import io.descoped.dc.dsl.api.Items;
import io.descoped.dc.dsl.api.Request;
import io.descoped.dc.dsl.api.Step;
import io.descoped.dc.dsl.language.SyntaxCodes;
import io.descoped.dc.dsl.syntax.SyntaxDiagnostic;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The limits a parse holds, since the text is input from outside: blocks nest at most 64 deep, at most 100 mistakes
 * are reported and then one that says the rest are not, a large text parses, and rubbish ends with diagnostics, never
 * with an exception or a stack overflow.
 */
class LimitsTest {

    private static final String HEAD = "specification S \"s\" {\n  uses api 1, jq 1\n  topic \"t\"\n  get f \"u\" {\n";
    private static final String TAIL = "  }\n}\n";
    private static final int LIMIT = SpecificationParser.MAX_NESTING;

    @Test
    void blocksNestSixtyFourDeep() {
        Request request = (Request) Texts.valid(nested(LIMIT)).tree().specification().functions().getFirst();
        int depth = 0;
        for (Step step = request.steps().getFirst(); step != null; depth++) {
            List<Step> steps = step instanceof Items items ? items.steps() : ((Each) step).steps();
            step = steps.isEmpty() ? null : steps.getFirst();
        }
        assertEquals(LIMIT, depth);
    }

    @Test
    void sixtyFiveNestedBlocksAreRefusedAtTheDeepestOnce() {
        ParseResult result = SpecificationParser.parse("deep.dc", nested(LIMIT + 1));
        assertEquals(1, result.diagnostics().size(), () -> Texts.diagnostics(result));
        SyntaxDiagnostic diagnostic = result.diagnostics().getFirst();
        assertEquals(SyntaxCodes.TOO_DEEP, diagnostic.code());
        assertEquals(LIMIT + 5, diagnostic.span().line());
        assertEquals("blocks nest too deep here: at most 64 items and each blocks can be nested in one another",
                diagnostic.message());
    }

    @Test
    void aHundredThousandNestedBlocksEndWithOneDiagnostic() {
        ParseResult result = assertDoesNotThrow(() -> SpecificationParser.parse("deep.dc", nested(100_000)));
        assertEquals(1, result.diagnostics().size(), () -> Texts.diagnostics(result));
        assertEquals(SyntaxCodes.TOO_DEEP, result.diagnostics().getFirst().code());
    }

    @Test
    void fiveHundredMistakesGiveAHundredDiagnosticsAndTheLastOne() {
        StringBuilder text = new StringBuilder("""
                specification S "s" {
                  uses api 1
                  topic "t"
                  feed f "u" {
                """);
        for (int i = 0; i < 500; i++) {
            text.append("    next n =\n");
        }
        ParseResult result = SpecificationParser.parse("many.dc", text.append(TAIL).toString());
        List<SyntaxDiagnostic> diagnostics = result.diagnostics();
        assertEquals(SpecificationParser.MAX_DIAGNOSTICS + 1, diagnostics.size());
        assertTrue(diagnostics.subList(0, 100).stream().allMatch(d -> d.code().equals(SyntaxCodes.EXPECTED)));
        assertEquals(6, diagnostics.get(0).span().line());
        assertEquals(105, diagnostics.get(99).span().line());
        SyntaxDiagnostic last = diagnostics.getLast();
        assertEquals(SyntaxCodes.TOO_MANY_MISTAKES, last.code());
        assertEquals("more than 100 mistakes: the rest are not reported", last.message());
        assertEquals(106, last.span().line());
    }

    @Test
    @Timeout(60)
    void aTwoMegabyteTextParses() {
        StringBuilder text = new StringBuilder("""
                specification LARGE "Large" {
                  uses api 1, jq 1, regex 1
                  topic "large"
                """);
        for (int i = 0; text.length() < 2 * 1024 * 1024; i++) {
            text.append("  // function ").append(i).append('\n')
                    .append("  feed f").append(i).append(" \"https://example.org/items/").append(i)
                    .append("?page=${page}\" {\n")
                    .append("    header Authorization = \"Bearer ${accessToken}\"\n")
                    .append("    start page = 1\n")
                    .append("    items jq '.items[]' key jq '.id' | regex '[0-9]+' {\n")
                    .append("      store entry with {\n        index = ").append(i).append("\n      }\n")
                    .append("      call f").append(i + 1).append("(id = jq '.id', all = body)\n")
                    .append("    }\n    next page = jq '.next' + 1\n  }\n\n");
        }
        ParseResult result = Texts.valid(text.append("}\n").toString());
        assertTrue(result.tree().specification().functions().size() > 4000);
    }

    @Test
    void rubbishEndsWithDiagnostics() {
        StringBuilder everyByte = new StringBuilder();
        for (char c = 0; c < 256; c++) {
            everyByte.append(c);
        }
        List<String> texts = List.of(everyByte.toString(), "\"", "${", "{".repeat(100_000),
                HEAD + "{".repeat(100_000), HEAD + "(".repeat(100_000), HEAD + "    store \"" + "x".repeat(1_000_000),
                HEAD + "    store ${" + "{".repeat(100_000), "specification", "\u0000￿\uD800");
        for (String text : texts) {
            ParseResult result = assertDoesNotThrow(() -> SpecificationParser.parse("rubbish.dc", text));
            assertFalse(result.diagnostics().isEmpty());
            assertTrue(result.diagnostics().size() <= SpecificationParser.MAX_DIAGNOSTICS + 1);
        }
    }

    @Test
    @Timeout(120)
    void changedDocumentsNeverThrowAndKeepTheirDiagnosticsInTheText() {
        Random random = new Random(20261204L);
        List<String> documents = new ArrayList<>();
        for (Path document : DocumentsTest.documents()) {
            documents.add(Texts.read(document));
        }
        String alphabet = "{}()=,|.$'\"\\/\n #abc19";
        for (int i = 0; i < 3000; i++) {
            String text = change(documents.get(random.nextInt(documents.size())), random, alphabet);
            ParseResult result = assertDoesNotThrow(() -> SpecificationParser.parse("changed.dc", text));
            assertTrue(result.diagnostics().size() <= SpecificationParser.MAX_DIAGNOSTICS + 1);
            for (SyntaxDiagnostic diagnostic : result.diagnostics()) {
                assertTrue(diagnostic.span().start() >= 0 && diagnostic.span().end() <= text.length(), text);
            }
        }
    }

    // a change of a few characters: some deleted, some put in, some replaced
    private static String change(String text, Random random, String alphabet) {
        StringBuilder changed = new StringBuilder(text);
        int changes = 1 + random.nextInt(4);
        for (int i = 0; i < changes && !changed.isEmpty(); i++) {
            int at = random.nextInt(changed.length());
            char c = alphabet.charAt(random.nextInt(alphabet.length()));
            switch (random.nextInt(3)) {
                case 0 -> changed.deleteCharAt(at);
                case 1 -> changed.insert(at, c);
                default -> changed.setCharAt(at, c);
            }
        }
        return changed.toString();
    }

    // depth items and each blocks nested in one another, each on a line of its own
    private static String nested(int depth) {
        StringBuilder text = new StringBuilder(HEAD);
        for (int i = 0; i < depth; i++) {
            text.append(i % 2 == 0 ? "    items body key body {\n" : "    each jq '.a' {\n");
        }
        text.append("    }\n".repeat(depth));
        return text.append(TAIL).toString();
    }
}
