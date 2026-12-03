package io.descoped.dc.core.el;

import org.apache.commons.jexl3.JexlException;

import java.util.ArrayList;
import java.util.List;

/**
 * Compiles the evaluated texts of a specification, each once, into the forms the handlers evaluate: a
 * {@link CompiledTemplate} gives text, a {@link CompiledExpression} gives a value. Each expression is parsed by the
 * sandbox's JEXL engine when the text is compiled, and a text that holds an expression that is not valid does not
 * compile: it throws {@link ExpressionSyntaxException}.
 * <p>
 * The scanner reads a text from the start. An expression starts at <code>${</code> and ends at the closing brace that
 * matches it: the braces inside it nest, and a brace inside a quoted string of the expression ({@code '...'} or
 * {@code "..."}, where a backslash escapes the next character) does not count. The text after the closing brace is
 * kept as it is written, so <code>${id}}</code> is the value of {@code id} followed by a brace. A <code>${</code> that is
 * never closed ({@value #UNTERMINATED}), and an expression with nothing but blanks between its braces
 * ({@value #SYNTAX}), are not valid; nor is one JEXL does not parse ({@value #SYNTAX}).
 */
public final class ExpressionCompiler {

    /**
     * The code of an expression that is empty or that JEXL does not parse.
     */
    public static final String SYNTAX = "expression.syntax";
    /**
     * The code of a <code>${</code> that is never closed.
     */
    public static final String UNTERMINATED = "expression.unterminated";

    private static final String START = "${";

    private ExpressionCompiler() {
    }

    /**
     * Compiles a text as a template: the text between the expressions is kept, and each expression is parsed.
     *
     * @param text the text, or {@code null}
     * @return the template; for {@code null}, one that holds no expression and whose text is {@code null}
     * @throws ExpressionSyntaxException if an expression of the text is not valid
     */
    public static CompiledTemplate template(String text) {
        if (text == null) {
            return new CompiledTemplate(null, List.of(), List.of());
        }
        Scan scan = scan(text);
        List<ParsedExpression> expressions = new ArrayList<>();
        for (Span span : scan.expressions()) {
            expressions.add(parse(text, span));
        }
        return new CompiledTemplate(text, scan.literals(), expressions);
    }

    /**
     * Compiles a text as one expression: its first expression, or, when it holds none, the whole text. Every
     * expression of the text must be valid, also those after the first. A text that holds none is parsed as JEXL when
     * it is JEXL; when it is not, the evaluation of its value parses it again and throws JEXL's exception, since many
     * fields use such a text as it is written and never evaluate it ({@link #value(String)} refuses it instead).
     *
     * @param text the text, or {@code null}
     * @return the expression
     * @throws ExpressionSyntaxException if an expression of the text is not valid
     */
    public static CompiledExpression expression(String text) {
        return expression(text, false);
    }

    /**
     * Compiles a text as one expression, as {@link #expression(String)} does, for a field that evaluates a text that
     * holds no expression as JEXL itself (a position, the expression of an {@code Eval}): such a text must then parse.
     *
     * @param text the text, or {@code null}
     * @return the expression
     * @throws ExpressionSyntaxException if an expression of the text is not valid, or the text holds none and is not
     *                                   JEXL
     */
    public static CompiledExpression value(String text) {
        return expression(text, true);
    }

    private static CompiledExpression expression(String text, boolean wholeTextIsJexl) {
        if (text == null) {
            return new CompiledExpression(null, false, ParsedExpression.unparsedWhenNotJexl(null, null));
        }
        Scan scan = scan(text);
        if (scan.expressions().isEmpty()) {
            ParsedExpression whole = wholeTextIsJexl
                    ? parse(text, new Span(0, text.length(), 0, text.length()))
                    : ParsedExpression.unparsedWhenNotJexl(text, text);
            return new CompiledExpression(text, false, whole);
        }
        List<ParsedExpression> expressions = new ArrayList<>();
        for (Span span : scan.expressions()) {
            expressions.add(parse(text, span));
        }
        return new CompiledExpression(text, true, expressions.getFirst());
    }

    private static ParsedExpression parse(String text, Span span) {
        String body = text.substring(span.bodyStart(), span.bodyEnd());
        try {
            return ParsedExpression.parse(text, body);
        } catch (JexlException e) {
            throw ExpressionSyntaxException.jexl(e, body, span.bodyStart(), span.start(), span.end());
        }
    }

    /**
     * Where an expression that starts at an offset ends, as the scanner reads it: after the brace that closes it.
     *
     * @param text  the text
     * @param start the offset of the expression's <code>${</code>
     * @return the offset after its closing brace, or {@code -1} when no brace closes it
     */
    public static int expressionEnd(String text, int start) {
        int close = closingBrace(text, start + START.length());
        return close < 0 ? -1 : close + 1;
    }

    // the literal pieces of a text and the expressions between them
    private static Scan scan(String text) {
        List<String> literals = new ArrayList<>();
        List<Span> expressions = new ArrayList<>();
        int literalStart = 0;
        int start = text.indexOf(START);
        while (start >= 0) {
            int close = closingBrace(text, start + START.length());
            if (close < 0) {
                throw ExpressionSyntaxException.unterminated(text, start);
            }
            Span span = new Span(start, close + 1, start + START.length(), close);
            if (text.substring(span.bodyStart(), span.bodyEnd()).isBlank()) {
                throw ExpressionSyntaxException.empty(span.start(), span.end());
            }
            literals.add(text.substring(literalStart, start));
            expressions.add(span);
            literalStart = span.end();
            start = text.indexOf(START, literalStart);
        }
        literals.add(text.substring(literalStart));
        return new Scan(literals, expressions);
    }

    // the offset of the brace that closes an expression whose JEXL text starts at the offset, or -1 when none does
    private static int closingBrace(String text, int from) {
        int depth = 0;
        int at = from;
        while (at < text.length()) {
            char c = text.charAt(at);
            if (c == '\'' || c == '"' || c == '`') {
                at = stringEnd(text, at);
                if (at < 0) {
                    return -1;
                }
            } else if (c == '{') {
                depth++;
            } else if (c == '}') {
                if (depth == 0) {
                    return at;
                }
                depth--;
            }
            at++;
        }
        return -1;
    }

    // the offset of the quote that ends a quoted string that starts at the offset, or -1 when nothing ends it
    private static int stringEnd(String text, int quote) {
        char closing = text.charAt(quote);
        int at = quote + 1;
        while (at < text.length()) {
            char c = text.charAt(at);
            if (c == closing) {
                return at;
            }
            at += c == '\\' ? 2 : 1;
        }
        return -1;
    }

    // the scanned text: one literal more than there are expressions
    private record Scan(List<String> literals, List<Span> expressions) {
    }

    // an expression as offsets in the text: from its ${ to after its closing brace, and its JEXL text between them
    private record Span(int start, int end, int bodyStart, int bodyEnd) {
    }
}
