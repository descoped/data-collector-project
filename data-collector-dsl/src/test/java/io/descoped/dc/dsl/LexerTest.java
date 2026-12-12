package io.descoped.dc.dsl;

import io.descoped.dc.dsl.api.Call;
import io.descoped.dc.dsl.api.HeaderLine;
import io.descoped.dc.dsl.api.Items;
import io.descoped.dc.dsl.api.Request;
import io.descoped.dc.dsl.api.Store;
import io.descoped.dc.dsl.core.Lexer;
import io.descoped.dc.dsl.core.Reporter;
import io.descoped.dc.dsl.core.Token;
import io.descoped.dc.dsl.core.Token.Kind;
import io.descoped.dc.dsl.language.SyntaxCodes;
import io.descoped.dc.dsl.syntax.CallValue;
import io.descoped.dc.dsl.syntax.DurationLiteral;
import io.descoped.dc.dsl.syntax.IntegerLiteral;
import io.descoped.dc.dsl.syntax.Placeholder;
import io.descoped.dc.dsl.syntax.RawLiteral;
import io.descoped.dc.dsl.syntax.StringLiteral;
import io.descoped.dc.dsl.syntax.SyntaxDiagnostic;
import io.descoped.dc.dsl.syntax.TextPart;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The lexical rules of the language, each, and the readings the parser trial chose where the draft was silent, which
 * the rules now state: keywords are contextual (1), {@code body}, {@code json-items} and {@code xml-items} as a term
 * are never a language (2), no token spans a line end (4), the escapes of a string (5), a <code>${</code> in a string (6),
 * ASCII letters and a trailing {@code -} in a name (7), the units of a duration and {@code 200..206} (8), {@code //}
 * in a literal is not a comment (9). Readings 10 to 13 are about the grammar and are in {@link GrammarTest} and
 * {@link DiagnosticsTest}; reading 3 is gone, since bindings are now written in braces.
 */
class LexerTest {

    private static final String SPECIFICATION = "specification";
    private static final String NAME = "name";

    // ---- comments

    @Test
    void aCommentRunsToTheEndOfItsLine() {
        assertEquals(List.of("// one", SPECIFICATION, "// two", NAME), texts("// one\nspecification // two\nname"));
        assertEquals(List.of("// crlf", "a"), texts("// crlf\r\na"));
    }

    @Test
    void doubleSlashInAStringOrARawLiteralIsNotAComment() {
        List<Token> tokens = tokens("\"http://a\" 'x//y' \"${f.g('//')}\" // the comment");
        assertEquals(List.of(Kind.STRING, Kind.RAW, Kind.STRING), kinds(tokens));
        assertEquals("// the comment", tokens.get(2).trailing().text());
    }

    // ---- names

    @Test
    void aNameIsAnAsciiLetterOrUnderscoreThenLettersDigitsUnderscoresAndHyphens() {
        assertEquals(List.of("loop-pages-until-done", "SKE-FREG-PLAYGROUND", "Content-Type", "_a1", "trailing-"),
                texts("loop-pages-until-done SKE-FREG-PLAYGROUND Content-Type _a1 trailing-"));
        assertEquals(List.of(Kind.WORD, Kind.WORD), kinds(tokens("a1 b")));
    }

    @Test
    void aHyphenInAVariableNameIsNoMistakeOfTheSyntax() {
        ParseResult result = SpecificationParser.parse("test.dc", """
                specification S "s" {
                  uses api 1
                  topic "t"
                  parameter my-var = "x"
                  feed f "u" {
                    start next- = 1
                    next next- = body
                  }
                }""");
        assertEquals(List.of(), result.diagnostics());
    }

    @Test
    void aLetterIsAnAsciiLetter() {
        ParseResult result = SpecificationParser.parse("test.dc",
                "specification Søk \"s\" { uses api 1 topic \"t\" get f \"u\" {} }");
        assertEquals(SyntaxCodes.UNEXPECTED_CHARACTER, result.diagnostics().getFirst().code());
        assertEquals("unexpected character 'ø'", result.diagnostics().getFirst().message());
    }

    // ---- strings

    @Test
    void aStringIsTextWithNamesAndCallsInIt() {
        StringLiteral string = string("\"Bearer ${accessToken} and ${sign.hmac(a, 'x', -2, true, setting 'k')}!\"");
        List<String> parts = string.parts().stream().map(part -> switch (part) {
            case TextPart text -> "text " + text.text();
            case Placeholder placeholder when placeholder.name() != null -> "name " + placeholder.name().text();
            case Placeholder placeholder -> "call " + placeholder.call().provider().text() + "."
                    + placeholder.call().function().text() + " " + placeholder.call().arguments().size();
        }).toList();
        assertEquals(List.of("text Bearer ", "name accessToken", "text  and ", "call sign.hmac 5", "text !"), parts);
    }

    @Test
    void theEscapesAreQuoteBackslashAndDollar() {
        StringLiteral string = string("\"a \\\" b \\\\ c \\${d}\"");
        TextPart text = assertInstanceOf(TextPart.class, string.parts().getFirst());
        assertEquals(1, string.parts().size());
        assertEquals("a \\\" b \\\\ c \\${d}", text.written());
        assertEquals("a \" b \\ c ${d}", text.text());
    }

    @Test
    void aLineFeedACarriageReturnAndATabAreEscapesToo() {
        StringLiteral string = string("\"a\\nb\\r\\nc\\td\"");
        TextPart text = assertInstanceOf(TextPart.class, string.parts().getFirst());
        assertEquals(1, string.parts().size());
        assertEquals("a\\nb\\r\\nc\\td", text.written());
        assertEquals("a\nb\r\nc\td", text.text());
    }

    @Test
    void anEscapedLineBreakIsTextAndTheStringStaysOnItsLine() {
        ParseResult result = Texts.valid("""
                specification S "a\\nb" {
                  uses api 1
                  topic "\\r\\n"
                  get f "u" {}
                }
                """);
        assertEquals(1, result.tree().specification().span().line());
        assertEquals("\"a\\nb\"", result.tree().specification().name().written());
    }

    @Test
    void anyOtherBackslashIsAMistake() {
        for (String escape : List.of("\\x", "\\N", "\\0", "\\b", "\\ ", "\\'", "\\{")) {
            ParseResult result = SpecificationParser.parse("test.dc", "specification S \"a" + escape
                    + "b\" { uses api 1 topic \"t\" get f \"u\" {} }");
            assertEquals(List.of(SyntaxCodes.UNKNOWN_ESCAPE), codes(result), escape);
            assertEquals(18, result.diagnostics().getFirst().span().start());
            assertEquals(20, result.diagnostics().getFirst().span().end());
            assertEquals("unknown escape in a string: the escapes are \\\", \\\\, \\$, \\n, \\r and \\t",
                    result.diagnostics().getFirst().message());
        }
    }

    @Test
    void aDollarNotBeforeABraceIsText() {
        StringLiteral string = string("\"costs $5 and $\"");
        assertEquals(1, string.parts().size());
        assertEquals("costs $5 and $", ((TextPart) string.parts().getFirst()).text());
    }

    @Test
    void aBraceOrAQuoteInARawArgumentOfACallBelongsToTheArgument() {
        StringLiteral string = string("\"${f.g('}\" ''')} end\"");
        CallValue call = assertInstanceOf(Placeholder.class, string.parts().getFirst()).call();
        assertEquals("}\" '", assertInstanceOf(RawLiteral.class, call.arguments().getFirst()).text());
        assertEquals(" end", ((TextPart) string.parts().get(1)).text());
    }

    // ---- placeholders

    // a ${ holds one name or one call and its }; anything else is a mistake at the ${, and the rest is text
    @Test
    void aPlaceholderHoldsANameOrACall() {
        for (String wrong : List.of("${}", "${ a}", "${a }", "${a + 1}", "${a.b}", "${a.b(c d)}", "${a.b(c ,d)}",
                "${a.b(f.g())}", "${a.b(c,)}", "${a")) {
            ParseResult result = SpecificationParser.parse("test.dc", "specification S \"s\" { uses api 1 topic \""
                    + wrong + "\" get f \"u\" {} }");
            assertEquals(List.of(SyntaxCodes.PLACEHOLDER), codes(result), wrong);
            assertEquals(40, result.diagnostics().getFirst().span().start(), wrong);
        }
        assertEquals(List.of(), codes(SpecificationParser.parse("test.dc", "specification S \"s\" { uses api 1, b 1"
                + " topic \"${a}${b.c()}${b.c(d, 'e', 1, false, setting 'f')}\" get f \"u\" {} }")));
    }

    // ---- raw literals

    @Test
    void aRawLiteralHasNoEscapesButTwoQuotesForAQuote() {
        RawLiteral raw = raw("'it''s \\d+ ${not} \"q\"'");
        assertEquals("it's \\d+ ${not} \"q\"", raw.text());
        assertEquals("'it''s \\d+ ${not} \"q\"'", raw.written());
        assertEquals("", raw("''").text());
        assertEquals("'", raw("''''").text());
    }

    // ---- numbers and durations

    @Test
    void numbersAreWhole() {
        Token token = tokens("100000").getFirst();
        assertEquals(Kind.NUMBER, token.kind());
        assertEquals(100000, ((IntegerLiteral) token.value()).value());
        assertEquals(List.of(Kind.NUMBER, Kind.RANGE, Kind.NUMBER), kinds(tokens("200..206")));
    }

    // a number may start with '-', and holds every long, the smallest too
    @Test
    void aNumberMayBeNegative() {
        assertEquals(-1, ((IntegerLiteral) tokens("-1").getFirst().value()).value());
        assertEquals("-1", ((IntegerLiteral) tokens("-1").getFirst().value()).written());
        assertEquals(Long.MIN_VALUE, ((IntegerLiteral) tokens("-9223372036854775808").getFirst().value()).value());
        assertEquals(Long.MAX_VALUE, ((IntegerLiteral) tokens("9223372036854775807").getFirst().value()).value());
        for (String tooLarge : List.of("-9223372036854775809", "9223372036854775808")) {
            ParseResult result = SpecificationParser.parse("test.dc", "specification S \"s\" {\n  uses api 1\n"
                    + "  topic \"t\"\n  parameter a = " + tooLarge + "\n  get f \"u\" {}\n}");
            assertEquals(List.of(SyntaxCodes.NUMBER_TOO_LARGE),
                    result.diagnostics().stream().map(SyntaxDiagnostic::code).toList(), tooLarge);
        }
    }

    // a '-' is a number's only when a digit follows it; in a name it is part of the name, and alone it is the sign of
    // a next's offset, which no value starts with
    @Test
    void aMinusStartsANumberOnlyBeforeADigit() {
        assertEquals(List.of(Kind.WORD), kinds(tokens("a-1")));
        assertEquals(List.of(Kind.WORD, Kind.NUMBER), kinds(tokens("a -1")));
        assertEquals(List.of(Kind.WORD, Kind.MINUS, Kind.NUMBER), kinds(tokens("a - 1")));
        ParseResult result = SpecificationParser.parse("test.dc", """
                specification S "s" {
                  uses api 1
                  topic "t"
                  parameter a = - 1
                  get f "u" {}
                }""");
        assertEquals(SyntaxCodes.EXPECTED, result.diagnostics().getFirst().code());
        assertTrue(result.diagnostics().getFirst().message().endsWith(", found '-'"),
                result.diagnostics().getFirst().message());
    }

    @Test
    void aDurationIsANumberAndAUnit() {
        List<String> units = new ArrayList<>();
        for (Token token : tokens("500ms 15s 2m 1h")) {
            assertEquals(Kind.DURATION, token.kind());
            units.add(((DurationLiteral) token.value()).unit());
        }
        assertEquals(List.of("ms", "s", "m", "h"), units);
        assertEquals(500, ((DurationLiteral) tokens("500ms").getFirst().value()).amount());
    }

    @Test
    void anUnknownUnitAndATooLargeNumberAreMistakes() {
        ParseResult unit = parseRequestLine("retry while 404 every 15sec");
        assertEquals(List.of(SyntaxCodes.UNKNOWN_UNIT), codes(unit));
        ParseResult large = parseRequestLine("accept 99999999999999999999");
        assertEquals(List.of(SyntaxCodes.NUMBER_TOO_LARGE), codes(large));
    }

    // ---- line ends

    @Test
    void noTokenSpansALineEnd() {
        for (String unclosed : List.of("\"text", "'query", "\"text ${a")) {
            List<Token> tokens = tokens(unclosed + "\nnext");
            assertEquals(2, tokens.size(), unclosed);
            assertTrue(tokens.getFirst().broken(), unclosed);
            assertEquals(unclosed.length(), tokens.getFirst().end(), unclosed);
            assertEquals("next", tokens.get(1).text());
            assertEquals(2, tokens.get(1).line());
        }
    }

    @Test
    void anUnclosedTokenIsReportedAtItsStartAndTheNextLineIsReadAsItIs() {
        ParseResult result = SpecificationParser.parse("test.dc", """
                specification S "s" {
                  uses api 1
                  topic "open
                  get f "u" {}
                }""");
        assertEquals(List.of(SyntaxCodes.UNCLOSED_STRING), codes(result));
        assertEquals(3, result.diagnostics().getFirst().span().line());
        assertEquals(9, result.diagnostics().getFirst().span().column());
        assertEquals(1, result.tree().specification().functions().size());
    }

    @Test
    void aLineEndsAtNewlineOrCarriageReturnNewline() {
        List<Token> tokens = tokens("a\r\nb\nc");
        assertEquals(List.of(1, 2, 3), tokens.stream().map(Token::line).toList());
        assertTrue(tokens.stream().allMatch(Token::firstOnLine));
        assertEquals("\"a\rb\"", string("\"a\rb\"").written());
    }

    // ---- contextual words

    @Test
    void everyWordCanAlsoBeAName() {
        Request request = (Request) Texts.valid("""
                specification store "s" {
                  uses api 1
                  topic "t"
                  get items "u" {
                    header accept = "x"
                    store file
                    call items(body = body)
                  }
                }""").tree().specification().functions().getFirst();
        assertEquals("items", request.name().text());
        assertEquals("accept", ((HeaderLine) request.lines().getFirst()).name().text());
        assertEquals("file", ((Store) request.steps().getFirst()).name().text());
        Call call = (Call) request.steps().get(1);
        assertEquals("items", call.function().text());
    }

    @Test
    void bodyJsonItemsAndXmlItemsAsATermAreNeverALanguage() {
        Items items = (Items) ((Request) Texts.valid("""
                specification S "s" {
                  uses api 1, jq 1
                  topic "t"
                  get f "u" {
                    items json-items key jq '.id' {}
                  }
                }""").tree().specification().functions().getFirst()).steps().getFirst();
        assertEquals("JsonItemsTerm", items.split().terms().getFirst().getClass().getSimpleName());
        ParseResult language = parseRequestLine("call f(a = body '.x')");
        assertFalse(language.diagnostics().isEmpty());
        assertEquals("expected ',' or ')' after an argument, found a query literal",
                language.diagnostics().getFirst().message());
    }

    // ---- helpers

    private static List<Token> tokens(String text) {
        Lexer lexer = new Lexer(text, new Reporter("test.dc"));
        List<Token> tokens = new ArrayList<>();
        for (Token token = lexer.next(); !token.is(Kind.END); token = lexer.next()) {
            tokens.add(token);
        }
        return tokens;
    }

    private static List<String> texts(String text) {
        return TokenWalk.lex(text);
    }

    private static List<Kind> kinds(List<Token> tokens) {
        return tokens.stream().map(Token::kind).toList();
    }

    private static StringLiteral string(String text) {
        return (StringLiteral) tokens(text).getFirst().value();
    }

    private static RawLiteral raw(String text) {
        return (RawLiteral) tokens(text).getFirst().value();
    }

    private static ParseResult parseRequestLine(String line) {
        return SpecificationParser.parse("test.dc", """
                specification S "s" {
                  uses api 1, jq 1, xpath 1, regex 1
                  topic "t"
                  get f "u" {
                    %s
                  }
                }""".formatted(line));
    }

    private static List<String> codes(ParseResult result) {
        return result.diagnostics().stream().map(SyntaxDiagnostic::code).toList();
    }
}
