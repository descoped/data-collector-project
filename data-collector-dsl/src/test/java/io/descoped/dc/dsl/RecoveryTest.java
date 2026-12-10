package io.descoped.dc.dsl;

import io.descoped.dc.dsl.api.Feed;
import io.descoped.dc.dsl.api.Items;
import io.descoped.dc.dsl.api.Request;
import io.descoped.dc.dsl.api.Store;
import io.descoped.dc.dsl.syntax.Specification;
import io.descoped.dc.dsl.syntax.SyntaxDiagnostic;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;

/**
 * After a mistake the parser goes on: two and three mistakes in one file are each reported once, in order, and
 * nothing else is, and the tree holds what could be read around them.
 */
class RecoveryTest {

    private static final String FILE = "recover.dc";
    private static final String TEXT = """
            specification RECOVER "Recover" {
              uses api 1, jq 1
              tpoic "recover"
              parameter baseURL = "https://example.org"

              feed page "${baseURL}/page?from=${fromPage}" {
                header Authorization =
                start fromPage = 1
                items jq '.items[]' key jq '.id' {
                  sotre entry
                  call detail(id = jq '.id')
                }
                nxet fromPage = jq '.next'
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
                "9:7 syntax.expected",
                "12:5 syntax.expected",
                "16:16 syntax.expected"), places(text));
    }

    @Test
    void fiveMistakesAtEveryLevelAreEachReportedOnceInOrder() {
        assertEquals(List.of(
                "3:3 syntax.expected",
                "8:5 syntax.expected",
                "10:7 syntax.expected",
                "13:5 syntax.expected",
                "17:16 syntax.expected"), places(TEXT));
    }

    @Test
    void twoMistakesOnOneLineAreReportedOnceForTheLine() {
        String text = TEXT.replace("    nxet fromPage = jq '.next'", "    next = = jq '.next' 'x'");
        List<String> places = places(text);
        assertEquals(5, places.size(), places::toString);
        assertEquals("13:10 syntax.expected", places.get(3));
    }

    @Test
    void theTreeHoldsWhatCouldBeReadAroundTheMistakes() {
        ParseResult result = SpecificationParser.parse(FILE, TEXT);
        Specification specification = result.tree().specification();
        assertEquals(1, specification.headers().size());
        assertEquals(2, specification.functions().size());
        Feed page = assertInstanceOf(Feed.class, specification.functions().get(0));
        assertEquals(List.of(), page.lines());
        assertEquals(1, page.paging().size());
        assertEquals(1, page.steps().size());
        Request detail = assertInstanceOf(Request.class, specification.functions().get(1));
        assertEquals(1, detail.steps().size());
    }

    @Test
    void aMissingClosingBraceOfANestedBlockIsReportedOnceAtTheNextFunction() {
        String text = TEXT.replace("      call detail(id = jq '.id')\n    }\n", "      call detail(id = jq '.id')\n");
        List<String> places = places(text);
        assertEquals("15:3 syntax.unclosed-block", places.get(places.size() - 2), places::toString);
        assertEquals(6, places.size(), places::toString);
    }

    @Test
    void aMissingClosingBraceOfAWithBlockIsReportedAtTheNextFunction() {
        String text = """
                specification RECOVER "Recover" {
                  uses api 1
                  topic "recover"

                  get page "u" {
                    items body key body {
                      store entry with {
                        get = "a"
                        post = "b"
                    }
                  }

                  get detail "u" {
                    store detail
                  }
                }
                """;
        assertEquals(List.of("13:3 syntax.unclosed-block"), places(text));
        Request page = (Request) SpecificationParser.parse(FILE, text).tree().specification().functions()
                .getFirst();
        Items items = assertInstanceOf(Items.class, page.steps().getFirst());
        Store store = assertInstanceOf(Store.class, items.steps().getFirst());
        assertEquals(List.of("get", "post"), store.state().entries().stream().map(entry -> entry.name().text())
                .toList());
    }

    @Test
    void anEntryOfAWithBlockAfterAMistakeIsReadAgainAlsoWhenItIsAString() {
        String text = """
                specification RECOVER "Recover" {
                  uses api 1
                  topic "recover"

                  get page "u" {
                    items body key body {
                      store entry with {
                        a "${a}"
                        "b c" = "b"
                        get = "g"
                      }
                    }
                  }
                }
                """;
        assertEquals(List.of("8:11 syntax.expected"), places(text));
        Request page = (Request) SpecificationParser.parse(FILE, text).tree().specification().functions()
                .getFirst();
        Store store = (Store) ((Items) page.steps().getFirst()).steps().getFirst();
        assertEquals(List.of("b c", "get"), store.state().entries().stream().map(entry -> entry.name().text())
                .toList());
    }

    private static List<String> places(String text) {
        return SpecificationParser.parse(FILE, text).diagnostics().stream().map(RecoveryTest::place).toList();
    }

    private static String place(SyntaxDiagnostic diagnostic) {
        return diagnostic.span().line() + ":" + diagnostic.span().column() + " " + diagnostic.code();
    }
}
