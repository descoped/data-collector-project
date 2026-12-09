package io.descoped.dc.dsl;

import io.descoped.dc.dsl.Token.Kind;
import io.descoped.dc.dsl.syntax.BooleanLiteral;
import io.descoped.dc.dsl.syntax.CallArgument;
import io.descoped.dc.dsl.syntax.CallValue;
import io.descoped.dc.dsl.syntax.Comment;
import io.descoped.dc.dsl.syntax.DurationLiteral;
import io.descoped.dc.dsl.syntax.IntegerLiteral;
import io.descoped.dc.dsl.syntax.Leading;
import io.descoped.dc.dsl.syntax.Name;
import io.descoped.dc.dsl.syntax.Placeholder;
import io.descoped.dc.dsl.syntax.RawLiteral;
import io.descoped.dc.dsl.syntax.SettingValue;
import io.descoped.dc.dsl.syntax.Span;
import io.descoped.dc.dsl.syntax.StringLiteral;
import io.descoped.dc.dsl.syntax.StringPart;
import io.descoped.dc.dsl.syntax.SyntaxNode;
import io.descoped.dc.dsl.syntax.TextPart;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * The modal lexer: it gives one token at a time, when the parser asks for it. The modes are scanning methods: the
 * outer language ({@link #next()}), a string ({@link #string}), which reads a placeholder for each <code>${</code> in
 * it ({@link #placeholder}: a name or a call of a function, and its <code>}</code>), and a raw literal
 * ({@link #raw}). No token spans a line end: a string or raw literal that is not closed on its line is reported at
 * its start and ends at the line end, so the next line is read as it is. A line
 * ends at <code>\n</code> or <code>\r\n</code>. Comments and blank lines are given to the tokens they stand before
 * or after.
 */
final class Lexer {

    private static final Set<String> UNITS = Set.of("ms", "s", "m", "h");
    private static final String MISSING_BEFORE_LINE_END = " started here is missing before the end of the line";

    private final String text;
    private final Reporter reporter;
    private int pos;
    private int line = 1;
    private int lineStart;
    // the line of the last token, comment or rubbish, for the blank lines; 0 before the first
    private int lastLine;
    // the line of the last token, for firstOnLine; 0 before the first
    private int tokenLine;
    // the leaf the last scan made
    private SyntaxNode value;

    Lexer(String text, Reporter reporter) {
        this.text = text;
        this.reporter = reporter;
    }

    /** The next token; at the end of the text, a token of kind END, again on each call. */
    Token next() {
        // a mistake in the token, or in rubbish right before it, makes the token broken
        int mark = reporter.attempts();
        List<Comment> comments = new ArrayList<>(0);
        skipTrivia(comments);
        int blankLines = Math.max(0, line - lastLine - 1);
        Leading leading = comments.isEmpty() && blankLines == 0 ? Leading.NONE : new Leading(comments, blankLines);
        int start = pos;
        int column = start - lineStart + 1;
        boolean firstOnLine = tokenLine != line;
        value = null;
        Kind kind = pos < text.length() ? scan(start, column) : Kind.END;
        int end = pos;
        tokenLine = line;
        lastLine = line;
        Comment trailing = kind == Kind.END ? null : trailingComment();
        return new Token(kind, start, end, line, column, text.substring(start, end), firstOnLine,
                reporter.attempts() > mark, leading, trailing, value);
    }

    private Kind scan(int start, int column) {
        char c = text.charAt(pos);
        if (isNameStart(c)) {
            scanName();
            return Kind.WORD;
        }
        if (isDigit(c) || (c == '-' && pos + 1 < text.length() && isDigit(text.charAt(pos + 1)))) {
            value = number(start, column);
            return value instanceof DurationLiteral ? Kind.DURATION : Kind.NUMBER;
        }
        switch (c) {
            case '"' -> {
                value = string(start, column);
                return Kind.STRING;
            }
            case '\'' -> {
                value = raw(start, column);
                return Kind.RAW;
            }
            case '.' -> {
                boolean range = at(pos + 1, '.');
                pos += range ? 2 : 1;
                return range ? Kind.RANGE : Kind.DOT;
            }
            case '<', '>', '!' -> {
                // startsToken lets a '!' through only when a '=' follows it
                pos += at(pos + 1, '=') ? 2 : 1;
                return Kind.COMPARISON;
            }
            default -> {
                pos++;
                return sign(c);
            }
        }
    }

    private static Kind sign(char c) {
        return switch (c) {
            case '{' -> Kind.OPEN_BRACE;
            case '}' -> Kind.CLOSE_BRACE;
            case '(' -> Kind.OPEN_PAREN;
            case ')' -> Kind.CLOSE_PAREN;
            case '=' -> Kind.EQUALS;
            case ',' -> Kind.COMMA;
            case '+' -> Kind.PLUS;
            case '-' -> Kind.MINUS;
            default -> Kind.PIPE;
        };
    }

    // ---- white space, comments and rubbish

    private void skipTrivia(List<Comment> comments) {
        while (pos < text.length()) {
            char c = text.charAt(pos);
            if (c == ' ' || c == '\t' || c == '\r') {
                pos++;
            } else if (c == '\n') {
                pos++;
                line++;
                lineStart = pos;
            } else if (startsComment(pos)) {
                comments.add(comment(Math.max(0, line - lastLine - 1)));
                lastLine = line;
            } else if (startsToken(pos)) {
                return;
            } else {
                rubbish();
            }
        }
    }

    private Comment trailingComment() {
        int p = pos;
        while (p < text.length() && (text.charAt(p) == ' ' || text.charAt(p) == '\t')) {
            p++;
        }
        if (!startsComment(p)) {
            return null;
        }
        pos = p;
        return comment(0);
    }

    private Comment comment(int blankLinesBefore) {
        int start = pos;
        while (!atLineEnd(pos)) {
            pos++;
        }
        return new Comment(span(start), text.substring(start, pos), blankLinesBefore);
    }

    /** Characters that start no token, up to white space or a token: reported once, by the first of them. */
    private void rubbish() {
        int start = pos;
        int first = text.codePointAt(pos);
        do {
            pos += Character.charCount(text.codePointAt(pos));
        } while (pos < text.length() && !isSpace(text.charAt(pos)) && !startsComment(pos) && !startsToken(pos));
        String shown = Reporter.character(first);
        report(SyntaxCodes.UNEXPECTED_CHARACTER, start, shown.length() == Character.charCount(first)
                ? "unexpected character '" + shown + "'" : "unexpected character " + shown);
        lastLine = line;
    }

    private boolean startsComment(int i) {
        return at(i, '/') && at(i + 1, '/');
    }

    private boolean startsToken(int i) {
        char c = text.charAt(i);
        return isNameStart(c) || isDigit(c) || "\"'{}()=,|<>.+-".indexOf(c) >= 0 || (c == '!' && at(i + 1, '='));
    }

    // ---- words and numbers

    private void scanName() {
        while (pos < text.length() && isNamePart(text.charAt(pos))) {
            pos++;
        }
    }

    // a whole number, with a '-' before it when it is negative, from Long.MIN_VALUE to Long.MAX_VALUE: counted as a
    // negative number, which reaches one further than a positive one
    private SyntaxNode number(int start, int column) {
        boolean negative = text.charAt(pos) == '-';
        if (negative) {
            pos++;
        }
        long limit = negative ? Long.MIN_VALUE : -Long.MAX_VALUE;
        long amount = 0;
        boolean tooLarge = false;
        while (pos < text.length() && isDigit(text.charAt(pos))) {
            int digit = text.charAt(pos) - '0';
            if (amount < limit / 10 || amount * 10 < limit + digit) {
                tooLarge = true;
            } else {
                amount = amount * 10 - digit;
            }
            pos++;
        }
        amount = negative ? amount : -amount;
        if (tooLarge) {
            report(SyntaxCodes.NUMBER_TOO_LARGE, start, "the number " + Reporter.shown(text.substring(start, pos))
                    + " is too large");
            amount = 0;
        }
        if (pos < text.length() && isNameStart(text.charAt(pos))) {
            int unitStart = pos;
            scanName();
            String unit = text.substring(unitStart, pos);
            if (!UNITS.contains(unit)) {
                report(SyntaxCodes.UNKNOWN_UNIT, unitStart, "unknown unit '" + Reporter.shown(unit)
                        + "' of a duration: the units are ms, s, m and h");
            }
            return new DurationLiteral(new Span(start, pos, line, column), text.substring(start, pos), amount, unit);
        }
        return new IntegerLiteral(new Span(start, pos, line, column), text.substring(start, pos), amount);
    }

    // ---- the string mode: text, the escapes \" \\ \$ \n \r \t, and placeholders

    private StringLiteral string(int start, int column) {
        pos++;
        List<StringPart> parts = new ArrayList<>();
        StringBuilder cooked = new StringBuilder();
        int textStart = pos;
        boolean closed = false;
        while (!atLineEnd(pos)) {
            char c = text.charAt(pos);
            if (c == '"') {
                closed = true;
                break;
            }
            if (c == '\\') {
                escape(cooked);
            } else if (c == '$' && at(pos + 1, '{')) {
                int placeholderStart = pos;
                Placeholder placeholder = placeholder(placeholderStart);
                if (placeholder == null) {
                    // reported; the rest is read as text
                    cooked.append("${");
                    pos = placeholderStart + 2;
                } else {
                    pos = placeholderStart;
                    addText(parts, textStart, cooked);
                    pos = placeholder.span().end();
                    parts.add(placeholder);
                    textStart = pos;
                }
            } else {
                cooked.append(c);
                pos++;
            }
        }
        addText(parts, textStart, cooked);
        if (closed) {
            pos++;
        } else {
            report(SyntaxCodes.UNCLOSED_STRING, start, "unclosed string: the \" that ends the string"
                    + MISSING_BEFORE_LINE_END);
        }
        return new StringLiteral(new Span(start, pos, line, column), text.substring(start, pos), parts);
    }

    private void escape(StringBuilder cooked) {
        char escaped = pos + 1 < text.length() ? text.charAt(pos + 1) : ' ';
        char character = switch (escaped) {
            case '"', '\\', '$' -> escaped;
            case 'n' -> '\n';
            case 'r' -> '\r';
            case 't' -> '\t';
            default -> 0;
        };
        if (character != 0) {
            cooked.append(character);
            pos += 2;
            return;
        }
        int end = atLineEnd(pos + 1) ? pos + 1 : pos + 1 + Character.charCount(text.codePointAt(pos + 1));
        reporter.error(SyntaxCodes.UNKNOWN_ESCAPE, pos, end, line, pos - lineStart + 1,
                "unknown escape in a string: the escapes are \\\", \\\\, \\$, \\n, \\r and \\t");
        cooked.append('\\');
        pos++;
    }

    private void addText(List<StringPart> parts, int textStart, StringBuilder cooked) {
        if (pos > textStart) {
            parts.add(new TextPart(span(textStart), text.substring(textStart, pos), cooked.toString()));
            cooked.setLength(0);
        }
    }

    // ---- placeholders: ${name} or ${provider.function(argument, ...)}, read on one line

    /**
     * The placeholder whose <code>${</code> is at the offset, as in a string; {@code null} when a placeholder does not
     * start there, which is reported. {@link Tokens} uses it to find the placeholders of a template, and reads only
     * where one ends.
     */
    Placeholder placeholderAt(int start) {
        pos = start;
        return placeholder(start);
    }

    // a name or a call and its '}', the position after it; null, reported, when the text there is not one
    private Placeholder placeholder(int start) {
        int column = start - lineStart + 1;
        pos = start + 2;
        Name name = scanNameNode();
        CallValue call = null;
        if (name != null && at(pos, '.')) {
            pos++;
            call = callRest(name);
            name = call == null ? null : name;
        }
        if (name == null || !at(pos, '}')) {
            reporter.error(SyntaxCodes.PLACEHOLDER, start, Math.max(pos, start + 2), line, column,
                    "a ${ in a string holds one name, or one call of a function, and its }: ${name} or"
                            + " ${provider.function(...)}");
            return null;
        }
        pos++;
        return new Placeholder(new Span(start, pos, line, column), text.substring(start, pos),
                call == null ? name : null, call);
    }

    // after a provider's name and its '.': the function's name and its arguments, each after ',' and spaces
    private CallValue callRest(Name provider) {
        Name function = scanNameNode();
        if (function == null || !at(pos, '(')) {
            return null;
        }
        pos++;
        List<CallArgument> arguments = new ArrayList<>();
        if (!at(pos, ')')) {
            CallArgument argument = callArgument();
            if (argument == null) {
                return null;
            }
            arguments.add(argument);
            while (at(pos, ',')) {
                pos++;
                while (at(pos, ' ')) {
                    pos++;
                }
                argument = callArgument();
                if (argument == null) {
                    return null;
                }
                arguments.add(argument);
            }
        }
        if (!at(pos, ')')) {
            return null;
        }
        pos++;
        return new CallValue(new Span(provider.span().start(), pos, line, provider.span().column()), provider, function,
                arguments);
    }

    // an argument of a call in a string: a name, a raw literal, a whole number, true, false or a setting
    private CallArgument callArgument() {
        int start = pos;
        if (at(pos, '\'')) {
            return placeholderRaw();
        }
        if (at(pos, '-') || (pos < text.length() && isDigit(text.charAt(pos)))) {
            return integerArgument(start);
        }
        Name name = scanNameNode();
        if (name == null) {
            return null;
        }
        if (name.text().equals("true") || name.text().equals("false")) {
            return new BooleanLiteral(name.span(), name.text().equals("true"));
        }
        if (name.text().equals("setting") && at(pos, ' ')) {
            while (at(pos, ' ')) {
                pos++;
            }
            RawLiteral setting = at(pos, '\'') ? placeholderRaw() : null;
            return setting == null ? null : new SettingValue(span(start), setting);
        }
        return name;
    }

    // a whole number as an argument of a call in a string, at its sign or first digit: null when it is a sign alone or
    // does not fit a long
    private IntegerLiteral integerArgument(int start) {
        pos++;
        while (pos < text.length() && isDigit(text.charAt(pos))) {
            pos++;
        }
        String written = text.substring(start, pos);
        if (written.equals("-")) {
            return null;
        }
        try {
            return new IntegerLiteral(span(start), written, Long.parseLong(written));
        } catch (NumberFormatException _) {
            return null;
        }
    }

    // a raw literal in a placeholder: null when it is not closed on its line, which the placeholder reports
    private RawLiteral placeholderRaw() {
        int start = pos;
        pos++;
        StringBuilder cooked = new StringBuilder();
        while (!atLineEnd(pos)) {
            char c = text.charAt(pos);
            if (c == '\'' && !at(pos + 1, '\'')) {
                pos++;
                return new RawLiteral(span(start), text.substring(start, pos), cooked.toString());
            }
            cooked.append(c);
            pos += c == '\'' ? 2 : 1;
        }
        return null;
    }

    private Name scanNameNode() {
        int start = pos;
        if (pos >= text.length() || !isNameStart(text.charAt(pos))) {
            return null;
        }
        scanName();
        return new Name(span(start), text.substring(start, pos));
    }

    // ---- the raw mode: nothing is an escape but '' for a quote

    private RawLiteral raw(int start, int column) {
        pos++;
        StringBuilder cooked = new StringBuilder();
        while (true) {
            if (atLineEnd(pos)) {
                report(SyntaxCodes.UNCLOSED_LITERAL, start, "unclosed query literal: the ' that ends the literal"
                        + MISSING_BEFORE_LINE_END);
                break;
            }
            char c = text.charAt(pos);
            if (c == '\'' && !at(pos + 1, '\'')) {
                pos++;
                break;
            }
            cooked.append(c);
            pos += c == '\'' ? 2 : 1;
        }
        return new RawLiteral(new Span(start, pos, line, column), text.substring(start, pos), cooked.toString());
    }

    // ---- helpers

    private void report(String code, int start, String message) {
        reporter.error(code, start, pos, line, start - lineStart + 1, message);
    }

    private Span span(int start) {
        return new Span(start, pos, line, start - lineStart + 1);
    }

    private boolean at(int i, char c) {
        return i < text.length() && text.charAt(i) == c;
    }

    private boolean atLineEnd(int i) {
        return i >= text.length() || text.charAt(i) == '\n' || (text.charAt(i) == '\r' && at(i + 1, '\n'));
    }

    private static boolean isSpace(char c) {
        return c == ' ' || c == '\t' || c == '\r' || c == '\n';
    }

    private static boolean isLetter(char c) {
        return (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z');
    }

    private static boolean isDigit(char c) {
        return c >= '0' && c <= '9';
    }

    private static boolean isNameStart(char c) {
        return isLetter(c) || c == '_';
    }

    private static boolean isNamePart(char c) {
        return isLetter(c) || isDigit(c) || c == '_' || c == '-';
    }
}
