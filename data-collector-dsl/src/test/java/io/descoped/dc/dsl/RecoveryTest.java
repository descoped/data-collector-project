package io.descoped.dc.dsl;

import io.descoped.dc.api.plan.Diagnostic;
import io.descoped.dc.dsl.syntax.Request;
import io.descoped.dc.dsl.syntax.Specification;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;

/**
 * After a mistake the parser goes on: two and three mistakes in one file are each reported once, in order, and
 * nothing else is, and the tree holds what could be read around them.
 */
class RecoveryTest {

    private static final String TEXT = """
            specification RECOVER "Recover" {
              tpoic "recover"
              var baseURL = "https://example.org"

              paginate loop {
                cursor fromPage = nextPage
                untill nextPage is null
                call page()
              }

              get page "${baseURL}/page" {
                header Authorization =
                items jq '.items[]' key jq '.id' {
                  sotre entry
                  call detail(id = jq '.id')
                }
                next nextPage = jq '.next'
              }

              get detail "${baseURL}/detail/${id}" {
                accept 200 404
                store detail
              }
            }
            """;

    @Test
    void threeMistakesInThreeBlocksAreEachReportedOnceInOrder() {
        String text = TEXT.replace("  tpoic \"recover\"\n", "  topic \"recover\"\n")
                .replace("    header Authorization =\n", "");
        assertEquals(List.of(
                "7:5 syntax.expected",
                "13:7 syntax.expected",
                "20:16 syntax.expected"), places(text));
    }

    @Test
    void fiveMistakesAtEveryLevelAreEachReportedOnceInOrder() {
        assertEquals(List.of(
                "2:3 syntax.expected",
                "7:5 syntax.expected",
                "13:5 syntax.expected",
                "14:7 syntax.expected",
                "21:16 syntax.expected"), places(TEXT));
    }

    @Test
    void twoMistakesOnOneLineAreReportedOnceForTheLine() {
        String text = TEXT.replace("    next nextPage = jq '.next'", "    next = = jq '.next' 'x'");
        List<String> places = places(text);
        assertEquals(6, places.size(), places::toString);
        assertEquals("17:10 syntax.expected", places.get(4));
    }

    @Test
    void theTreeHoldsWhatCouldBeReadAroundTheMistakes() {
        ParseResult result = SpecificationParser.parse("recover.dc", TEXT);
        Specification specification = result.tree().specification();
        assertEquals(1, specification.headers().size());
        assertEquals(3, specification.functions().size());
        Request page = assertInstanceOf(Request.class, specification.functions().get(1));
        assertEquals(List.of(), page.lines());
        assertEquals(2, page.steps().size());
        Request detail = assertInstanceOf(Request.class, specification.functions().get(2));
        assertEquals(1, detail.steps().size());
    }

    @Test
    void aMissingClosingBraceOfANestedBlockIsReportedOnceAtTheNextFunction() {
        String text = TEXT.replace("      call detail(id = jq '.id')\n    }\n", "      call detail(id = jq '.id')\n");
        List<String> places = places(text);
        assertEquals("19:3 syntax.unclosed-block", places.get(places.size() - 2), places::toString);
        assertEquals(6, places.size(), places::toString);
    }

    private static List<String> places(String text) {
        return SpecificationParser.parse("recover.dc", text).diagnostics().stream().map(RecoveryTest::place).toList();
    }

    private static String place(Diagnostic diagnostic) {
        return diagnostic.origin().line() + ":" + diagnostic.origin().column() + " " + diagnostic.code();
    }
}
