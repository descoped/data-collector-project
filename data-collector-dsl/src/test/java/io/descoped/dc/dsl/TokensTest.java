package io.descoped.dc.dsl;

import io.descoped.dc.dsl.syntax.Expression;
import io.descoped.dc.dsl.syntax.RawLiteral;
import io.descoped.dc.dsl.syntax.StringLiteral;
import io.descoped.dc.dsl.syntax.TextPart;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Texts written as tokens: each token reads back, in a specification, as the text it was written from; the escapes
 * are exactly those the lexer needs; and a text that no token can hold gives nothing.
 */
class TokensTest {

    private static final String LINE_END = "a\nb";
    private static final String EMPTY = "";

    @Test
    void aNameIsWhatTheLexerReadsAsOneWord() {
        for (String name : List.of("a", "_", "loop-pages-until-done", "Content-Type", "trailing-", "x1", "body",
                "store")) {
            assertTrue(Tokens.isName(name), name);
        }
        for (String text : List.of(EMPTY, "1a", "-a", "a b", "a.b", "a:b", " a", "a ", "æ", "a//b", "a\n")) {
            assertFalse(Tokens.isName(text), text);
        }
    }

    @Test
    void aStringEscapesItsQuoteItsBackslashAndADollarBeforeABrace() {
        assertEquals("\"plain\"", written(Tokens.string("plain")));
        assertEquals("\"a \\\"b\\\" \\\\c\"", written(Tokens.string("a \"b\" \\c")));
        assertEquals("\"\\${x} $ $$ $}\"", written(Tokens.string("${x} $ $$ $}")));
        assertEquals("\"\"", written(Tokens.string(EMPTY)));
        assertEquals("\"æøå | ' {}\"", written(Tokens.string("æøå | ' {}")));
    }

    @Test
    void aTemplateKeepsItsExpressionsAndEscapesTheTextBetweenThem() {
        assertEquals("\"Bearer ${token}\"", written(Tokens.template("Bearer ${token}")));
        assertEquals("\"\\\"${a + \"}\"}\\\\\"", written(Tokens.template("\"${a + \"}\"}\\")));
        assertEquals("\"$${a}$\"", written(Tokens.template("$${a}$")));
        assertEquals("\"${{'}': 1}}\"", written(Tokens.template("${{'}': 1}}")));
        assertEquals("\"${}\"", written(Tokens.template("${}")));
    }

    @Test
    void aTemplateGivesItsPartsAsTheLexerReadsThem() {
        StringLiteral string = Tokens.template("a ${b} c").orElseThrow();
        assertEquals(3, string.parts().size());
        assertInstanceOf(TextPart.class, string.parts().get(0));
        assertEquals("b", ((Expression) string.parts().get(1)).source());
        assertEquals(" c", ((TextPart) string.parts().get(2)).text());
    }

    @Test
    void anExpressionIsWrittenBetweenItsBraces() {
        Expression expression = Tokens.expression("a + '}' + {b: `{`}").orElseThrow();
        assertEquals("${a + '}' + {b: `{`}}", expression.written());
        assertEquals("a + '}' + {b: `{`}", expression.source());
        assertEquals("${}", Tokens.expression(EMPTY).orElseThrow().written());
        assertEquals("${\"\\\"\"}", Tokens.expression("\"\\\"\"").orElseThrow().written());
    }

    @Test
    void aRawLiteralDoublesItsQuotes() {
        RawLiteral raw = Tokens.raw("'a' \\ \"b\" ${c}").orElseThrow();
        assertEquals("'''a'' \\ \"b\" ${c}'", raw.written());
        assertEquals("'a' \\ \"b\" ${c}", raw.text());
        assertEquals("''", Tokens.raw(EMPTY).orElseThrow().written());
        assertEquals("''''", Tokens.raw("'").orElseThrow().written());
    }

    @Test
    void noTokenHoldsALineEnd() {
        assertEquals(Optional.empty(), Tokens.string(LINE_END));
        assertEquals(Optional.empty(), Tokens.string("a\r\nb"));
        assertEquals(Optional.empty(), Tokens.template(LINE_END));
        assertEquals(Optional.empty(), Tokens.template("${a\nb}"));
        assertEquals(Optional.empty(), Tokens.expression(LINE_END));
        assertEquals(Optional.empty(), Tokens.raw(LINE_END));
    }

    @Test
    void aCarriageReturnAloneIsNoLineEnd() {
        assertEquals("\"a\rb\"", written(Tokens.string("a\rb")));
        assertEquals("'a\r'", Tokens.raw("a\r").orElseThrow().written());
        assertEquals("${a\r}", Tokens.expression("a\r").orElseThrow().written());
    }

    @Test
    void anExpressionThatDoesNotCloseWhereItEndsGivesNothing() {
        assertEquals(Optional.empty(), Tokens.expression("a}b"));
        assertEquals(Optional.empty(), Tokens.expression("{a"));
        assertEquals(Optional.empty(), Tokens.expression("'a"));
        assertEquals(Optional.empty(), Tokens.expression("'a\\'"));
        assertEquals(Optional.empty(), Tokens.template("${a"));
        assertEquals(Optional.empty(), Tokens.template("x ${'a} y"));
        assertEquals(Optional.empty(), Tokens.template("${"));
    }

    @Test
    void everyTokenReadsBackInASpecification() {
        String text = """
                specification S %s {
                  header h = %s
                  var v = %s

                  get f "u" {
                    next n = jq %s
                  }
                }
                """.formatted(written(Tokens.string("\"${s}\" \\")), written(Tokens.template("\"${a + \"}\"}\\ $")),
                Tokens.expression("'}' + {}").orElseThrow().written(), Tokens.raw("'x'").orElseThrow().written());
        ParseResult result = SpecificationParser.parse("tokens.dc", text);
        assertEquals(List.of(), result.diagnostics());
        assertEquals(text, SpecificationFormatter.format(result.tree()));
    }

    @Test
    void aNullTextIsRefused() {
        assertThrows(NullPointerException.class, () -> Tokens.isName(null));
        assertThrows(NullPointerException.class, () -> Tokens.string(null));
        assertThrows(NullPointerException.class, () -> Tokens.template(null));
        assertThrows(NullPointerException.class, () -> Tokens.expression(null));
        assertThrows(NullPointerException.class, () -> Tokens.raw(null));
    }

    private static String written(Optional<StringLiteral> string) {
        return string.orElseThrow().written();
    }
}
