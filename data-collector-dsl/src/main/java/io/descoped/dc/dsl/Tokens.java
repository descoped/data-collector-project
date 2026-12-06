package io.descoped.dc.dsl;

import io.descoped.dc.dsl.Token.Kind;
import io.descoped.dc.dsl.syntax.Expression;
import io.descoped.dc.dsl.syntax.Name;
import io.descoped.dc.dsl.syntax.RawLiteral;
import io.descoped.dc.dsl.syntax.StringLiteral;
import io.descoped.dc.dsl.syntax.StringPart;
import io.descoped.dc.dsl.syntax.TextPart;

import java.util.Objects;
import java.util.Optional;

/**
 * Texts written as tokens of the language: whether a text is a name, a text written as a string, an expression or a
 * raw literal, and a name that may be written as a word or a string. It is for a syntax tree built to be printed
 * ({@link SpecificationFormatter#format(io.descoped.dc.dsl.syntax.SpecificationFile)}), whose leaves are written as
 * the parser keeps them.
 * <p>
 * Each method writes the token and reads it back with the lexer, and gives the token as the lexer reads it only when
 * that gives back exactly the text it was given. A text that no token of the kind can hold gives nothing: a raw
 * literal or an expression with a line end (<code>\n</code>, so also <code>\r\n</code>), which no token spans, an
 * expression whose braces do not balance or that leaves a quote open, and a name written as a string that is empty or
 * holds a control character. A string holds every text: a line feed, a carriage return and a tab are written as the
 * escapes <code>\n</code>, <code>\r</code> and <code>\t</code>. The spans of a token are those of the token written
 * alone. Each method takes time linear in the length of the text.
 */
public final class Tokens {

    private static final String FILE = "token";
    private static final String EXPRESSION_START = "${";
    private static final String QUOTE = "'";

    private Tokens() {
    }

    /**
     * Whether a text is a name: an ASCII letter or <code>_</code>, then ASCII letters, digits, <code>_</code> and
     * <code>-</code>. Every word of the grammar is a name too.
     *
     * @param text the text
     * @return {@code true} when the lexer reads the text as one name
     * @throws NullPointerException if the text is {@code null}
     */
    public static boolean isName(String text) {
        Token token = token(Objects.requireNonNull(text, "text"));
        return token != null && token.is(Kind.WORD);
    }

    /**
     * Whether a text is a name that a query reads alone, as the value of that name: a name ({@link #isName}) that is
     * not {@code body}, {@code json-items} or {@code xml-items}, which are terms of their own, and not a word that
     * starts a statement, which a query never takes, so that a query that is missing does not take the word of the next
     * statement. Such a name is read in a query as <code>${name}</code> is.
     *
     * @param text the text
     * @return {@code true} when a query reads the text alone as a name
     * @throws NullPointerException if the text is {@code null}
     */
    public static boolean isNameTerm(String text) {
        return isName(text) && Parser.isNameTerm(text);
    }

    /**
     * A text written as a string that holds no expression: a <code>"</code> and a backslash are escaped, and so is a
     * <code>$</code> right before <code>{</code>, which would start an expression; a line feed, a carriage return
     * and a tab are written <code>\n</code>, <code>\r</code> and <code>\t</code>.
     *
     * @param text the text the string gives
     * @return the string, whose parts are text only; nothing only should the lexer not read it back as the text,
     *         which no text gives
     * @throws NullPointerException if the text is {@code null}
     */
    public static Optional<StringLiteral> string(String text) {
        Objects.requireNonNull(text, "text");
        StringBuilder written = new StringBuilder(text.length() + 2).append('"');
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == '$' && i + 1 < text.length() && text.charAt(i + 1) == '{') {
                written.append('\\');
            }
            escaped(written, c);
        }
        return stringToken(written.append('"').toString())
                .filter(string -> string.parts().stream().allMatch(TextPart.class::isInstance))
                .filter(string -> text.equals(joined(string)));
    }

    /**
     * A name that may be written as a word or as a string: the name of a header, a claim, a part or an entry of a
     * store's state, which another system reads. It is a word when the text is a name ({@link #isName}), and
     * otherwise a string of plain text, written as {@link #string} writes it.
     *
     * @param text the name
     * @return the name, its {@link Name#text()} the text and its {@link Name#written()} the word or the string;
     *         nothing when the text is empty or holds a control character, which a name written as a string cannot
     *         hold
     * @throws NullPointerException if the text is {@code null}
     */
    public static Optional<Name> name(String text) {
        Objects.requireNonNull(text, "text");
        Token token = token(text);
        if (token != null && token.is(Kind.WORD)) {
            return Optional.of(new Name(token.span(), text));
        }
        if (!isStringName(text)) {
            return Optional.empty();
        }
        return string(text).map(string -> new Name(string.span(), text, string.written()));
    }

    /** Whether a name written as a string may hold the text: it is not empty and holds no control character. */
    static boolean isStringName(String text) {
        return !text.isEmpty() && text.chars().noneMatch(Character::isISOControl);
    }

    /**
     * A template written as a string: text with expressions in it, each written <code>${...}</code>. Each
     * <code>${</code> of the template starts an expression, which runs to its closing brace as the lexer reads one
     * in a string, and is written as it is; in the text between them, a <code>"</code> and a backslash are escaped,
     * and a line feed, a carriage return and a tab are written <code>\n</code>, <code>\r</code> and <code>\t</code>.
     *
     * @param template the template
     * @return the string, whose parts joined, each expression as <code>${source}</code>, are the template; nothing
     *         when a <code>${</code> of the template has an expression that does not close, also when a line end in
     *         it ends it first
     * @throws NullPointerException if the template is {@code null}
     */
    public static Optional<StringLiteral> template(String template) {
        Objects.requireNonNull(template, "template");
        Reporter reporter = new Reporter(FILE);
        Lexer lexer = new Lexer(template, reporter);
        StringBuilder written = new StringBuilder(template.length() + 2).append('"');
        int i = 0;
        while (i < template.length()) {
            char c = template.charAt(i);
            if (template.startsWith(EXPRESSION_START, i)) {
                int end = lexer.expressionAt(i).span().end();
                if (reporter.attempts() > 0) {
                    return Optional.empty();
                }
                written.append(template, i, end);
                i = end;
                continue;
            }
            escaped(written, c);
            i++;
        }
        return stringToken(written.append('"').toString())
                .filter(string -> string.parts().stream()
                        .noneMatch(part -> part instanceof TextPart text && text.text().contains(EXPRESSION_START)))
                .filter(string -> template.equals(joined(string)));
    }

    /**
     * An expression written <code>${source}</code>.
     *
     * @param source the expression, as written between <code>${</code> and <code>}</code>
     * @return the expression, or nothing when the lexer would not read the source as one expression: its braces do
     *         not balance, a quote in it is not closed, or it holds a line end
     * @throws NullPointerException if the source is {@code null}
     */
    public static Optional<Expression> expression(String source) {
        Objects.requireNonNull(source, "source");
        Token token = token(EXPRESSION_START + source + "}");
        if (token == null || !token.is(Kind.EXPRESSION)) {
            return Optional.empty();
        }
        Expression expression = (Expression) token.value();
        return source.equals(expression.source()) ? Optional.of(expression) : Optional.empty();
    }

    /**
     * A query written as a raw literal, <code>'...'</code>, each <code>'</code> in it written <code>''</code>.
     *
     * @param query the query
     * @return the raw literal, or nothing when the query holds a line end
     * @throws NullPointerException if the query is {@code null}
     */
    public static Optional<RawLiteral> raw(String query) {
        Objects.requireNonNull(query, "query");
        Token token = token(QUOTE + query.replace(QUOTE, QUOTE + QUOTE) + QUOTE);
        if (token == null || !token.is(Kind.RAW)) {
            return Optional.empty();
        }
        RawLiteral raw = (RawLiteral) token.value();
        return query.equals(raw.text()) ? Optional.of(raw) : Optional.empty();
    }

    private static Optional<StringLiteral> stringToken(String written) {
        Token token = token(written);
        return token != null && token.is(Kind.STRING) ? Optional.of((StringLiteral) token.value()) : Optional.empty();
    }

    // the one token the text is, read with no mistake; null when the text is not exactly one token
    private static Token token(String text) {
        Reporter reporter = new Reporter(FILE);
        Token token = new Lexer(text, reporter).next();
        boolean whole = token.start() == 0 && token.end() == text.length() && token.trailing() == null;
        return whole && reporter.attempts() == 0 ? token : null;
    }

    // a character of a string's text, escaped where the lexer needs it; a '$' is escaped by the caller
    private static void escaped(StringBuilder written, char c) {
        switch (c) {
            case '"', '\\' -> written.append('\\').append(c);
            case '\n' -> written.append("\\n");
            case '\r' -> written.append("\\r");
            case '\t' -> written.append("\\t");
            default -> written.append(c);
        }
    }

    // the text of a string's parts, each expression as ${source}
    private static String joined(StringLiteral string) {
        StringBuilder text = new StringBuilder();
        for (StringPart part : string.parts()) {
            switch (part) {
                case TextPart textPart -> text.append(textPart.text());
                case Expression expression -> text.append(EXPRESSION_START).append(expression.source()).append('}');
            }
        }
        return text.toString();
    }
}
