package io.descoped.dc.dsl;

import io.descoped.dc.dsl.api.HeaderLine;
import io.descoped.dc.dsl.api.Part;
import io.descoped.dc.dsl.api.Request;
import io.descoped.dc.dsl.api.Source;
import io.descoped.dc.dsl.api.StateEntry;
import io.descoped.dc.dsl.api.Store;
import io.descoped.dc.dsl.auth.Claim;
import io.descoped.dc.dsl.auth.OAuth;
import io.descoped.dc.dsl.syntax.Name;
import io.descoped.dc.dsl.syntax.Specification;
import io.descoped.dc.dsl.syntax.SyntaxDiagnostic;
import io.descoped.dc.dsl.syntax.Tokens;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The names that another system reads, of a header, a claim, a part and an entry of a store's state, may be written
 * as a string of plain text; every other name is a word. And an entry of a store's state may be named with a word
 * that starts a function.
 */
class StringNamesTest {

    private static final String TEXT = """
            specification S "s" {
              uses api 1, auth 1
              topic "t"
              source "https://example.org" {
                header "X-Api.Version" = "1"
              }
              auth grant oauth {
                issuer "https://i.example/"
                client id "c"
                client certificate "b"
                grant jwt bearer
                claim "https://example.org/role" = "reader"
                claim plain = "p"
              }

              post f "u" {
                header "a b \\"c\\" \\\\ \\$" = "v"
                part "file[]" file "a.txt" = "x"
                part "\u00e6\u00f8\u00e5" = "y"
                store entry with {
                  "get" = "1"
                  "a b" = "${b}"
                  c = "c"
                }
              }
            }
            """;

    @Test
    void aNameInEachOfTheFourPlacesMayBeAString() {
        Specification specification = Texts.valid(TEXT).tree().specification();
        HeaderLine header = (HeaderLine) ((Source) specification.headers().get(1)).lines().getFirst();
        assertName("X-Api.Version", "\"X-Api.Version\"", header.name());
        OAuth oauth = (OAuth) specification.headers().get(2);
        assertName("https://example.org/role", "\"https://example.org/role\"",
                ((Claim) oauth.lines().get(4)).name());
        assertName("plain", "plain", ((Claim) oauth.lines().get(5)).name());
        Request request = (Request) specification.functions().getFirst();
        assertName("a b \"c\" \\ $", "\"a b \\\"c\\\" \\\\ \\$\"", ((HeaderLine) request.lines().get(0)).name());
        assertName("file[]", "\"file[]\"", ((Part) request.lines().get(1)).name());
        assertName("\u00e6\u00f8\u00e5", "\"\u00e6\u00f8\u00e5\"", ((Part) request.lines().get(2)).name());
        List<Name> entries = ((Store) request.steps().getFirst()).state().entries().stream()
                .map(StateEntry::name).toList();
        assertName("get", "\"get\"", entries.get(0));
        assertName("a b", "\"a b\"", entries.get(1));
        assertName("c", "c", entries.get(2));
    }

    @Test
    void theFormatterPrintsAStringNameAsWritten() {
        assertEquals(TEXT, SpecificationFormatter.format("test.dc", TEXT).text());
    }

    @Test
    void theFunctionWordsAreEntriesOfAWithBlock() {
        String text = """
                specification S "s" {
                  uses api 1
                  topic "t"

                  get f "u" {
                    store entry with {
                      get = "1"
                      post = "2"
                      put = "3"
                      delete = "4"
                      feed = "5"
                    }
                  }

                  feed p "u" {
                    start a = 1
                    call f()
                    next a = body
                  }
                }
                """;
        Specification specification = Texts.valid(text).tree().specification();
        assertEquals(2, specification.functions().size());
        Store store = (Store) ((Request) specification.functions().getFirst()).steps().getFirst();
        assertEquals(List.of("get", "post", "put", "delete", "feed"), store.state().entries().stream()
                .map(entry -> entry.name().written()).toList());
    }

    @Test
    void aStringWhereANameMustBeAWordIsAMistake() {
        assertEquals("5:13 syntax.expected: expected the name of the parameter after 'parameter', found a string",
                mistake("  parameter \"a b\" = \"1\"\n"));
        assertEquals("6:7 syntax.expected: expected the name of the function after 'get', found a string",
                mistake("\n  get \"g h\" \"u\" {}\n"));
        assertEquals("7:11 syntax.expected: expected the name of the paging value after 'start', found a string",
                mistake("\n  feed p \"u\" {\n    start \"a\" = 1\n    next a = body\n  }\n"));
    }

    @Test
    void aStringNameWithAPlaceholderIsAMistakeThatDoesNotShowTheString() {
        assertEquals("6:12 syntax.placeholder-in-name: a name written as a string is a plain string and cannot contain"
                + " a ${name}: write a $ before { as \\$", mistake(source("header \"secret-${token}\" = \"1\"")));
    }

    @Test
    void anEmptyStringNameIsAMistake() {
        assertEquals("6:12 syntax.invalid-name: a name written as a string cannot be empty",
                mistake(source("header \"\" = \"1\"")));
    }

    @Test
    void aStringNameWithAControlCharacterIsAMistakeAlsoWhenEscaped() {
        String expected = "6:12 syntax.invalid-name: a name written as a string cannot contain a control character,"
                + " not even as an escape";
        assertEquals(expected, mistake(source("header \"a\\tb\" = \"1\"")));
        assertEquals(expected, mistake(source("header \"a\\nb\" = \"1\"")));
        assertEquals(expected, mistake(source("header \"a\u0007b\" = \"1\"")));
        assertTrue(Tokens.isStringName("a b"));
        assertFalse(Tokens.isStringName("a\u0085b"));
    }

    private static void assertName(String text, String written, Name name) {
        assertEquals(text, name.text());
        assertEquals(written, name.written());
        assertEquals(!written.equals(text), name.isString());
    }

    // a source with one line in its block, which starts on the fifth line of the text of mistake, the line on the sixth
    private static String source(String line) {
        return "  source \"u\" {\n    " + line + "\n  }\n";
    }

    // the one diagnostic of a specification with the lines added after its topic, as line:column code: message
    private static String mistake(String lines) {
        String text = "specification S \"s\" {\n  uses api 1\n  topic \"t\"\n\n" + lines + "\n  get f \"u\" {}\n}\n";
        List<SyntaxDiagnostic> diagnostics = SpecificationParser.parse("test.dc", text).diagnostics();
        assertEquals(1, diagnostics.size(), diagnostics::toString);
        SyntaxDiagnostic diagnostic = diagnostics.getFirst();
        return diagnostic.span().line() + ":" + diagnostic.span().column() + " " + diagnostic.code() + ": "
                + diagnostic.message();
    }
}
