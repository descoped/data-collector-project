package io.descoped.dc.api.model.core;

import io.descoped.dc.api.model.FunctionArgument;
import io.descoped.dc.api.model.FunctionCall;
import io.descoped.dc.api.model.Literal;
import io.descoped.dc.api.model.Reference;
import io.descoped.dc.api.model.Setting;
import io.descoped.dc.api.model.Template;

import java.util.ArrayList;
import java.util.List;

/**
 * Reads the text of a {@link Template} into its parts, as the text language writes it in a string: every
 * <code>${</code> starts a name or a call and ends at its <code>}</code>.
 * <pre>
 * placeholder = "${" ( name | name "." name "(" [ argument { "," { " " } argument } ] ")" ) "}" ;
 * argument    = name | "'" text "'" | whole number | "true" | "false" | "setting" " " { " " } "'" text "'" ;
 * </pre>
 * A name is an ASCII letter or {@code _}, then ASCII letters, digits, {@code _} and {@code -}; a whole number has an
 * optional {@code -} and digits, and is a {@code long}; in a text in quotes a quote is written twice. The name
 * {@code true} and {@code false} are the booleans. A failure gives the offset of the <code>${</code>, never the text.
 */
public final class TemplateText {

    /** What opens a placeholder in a text. */
    public static final String START = "${";
    private static final String SETTING = "setting";

    private final String text;
    private int pos;

    private TemplateText(String text) {
        this.text = text;
    }

    /**
     * The parts of a text.
     *
     * @param text the text
     * @return the parts
     * @throws IllegalArgumentException if a <code>${</code> does not hold a name or a call and its <code>}</code>
     */
    public static List<Template.Part> parts(String text) {
        List<Template.Part> parts = new ArrayList<>();
        int plainStart = 0;
        int start = text.indexOf(START);
        while (start >= 0) {
            if (start > plainStart) {
                parts.add(new Template.Plain(text.substring(plainStart, start)));
            }
            TemplateText reading = new TemplateText(text);
            reading.pos = start + START.length();
            parts.add(reading.placeholder(start));
            plainStart = reading.pos;
            start = text.indexOf(START, plainStart);
        }
        if (plainStart < text.length()) {
            parts.add(new Template.Plain(text.substring(plainStart)));
        }
        return List.copyOf(parts);
    }

    private Template.Part placeholder(int start) {
        try {
            String name = name();
            Template.Part part = at('.') ? new Template.Call(call(name)) : new Template.Name(name);
            expect('}');
            return part;
        } catch (IllegalArgumentException _) {
            throw new IllegalArgumentException("The ${ at offset " + start + " of the string contains no name or call"
                    + " of a function and its }: ${name} or ${provider.function(...)}");
        }
    }

    // after the provider's name and its '.': the function's name and its arguments in ( )
    private FunctionCall call(String provider) {
        pos++;
        String function = name();
        expect('(');
        List<FunctionArgument> arguments = new ArrayList<>();
        if (!at(')')) {
            arguments.add(argument());
            while (at(',')) {
                pos++;
                while (at(' ')) {
                    pos++;
                }
                arguments.add(argument());
            }
        }
        expect(')');
        return new FunctionCall(provider, function, arguments);
    }

    private FunctionArgument argument() {
        if (at('\'')) {
            return new Template(quoted());
        }
        if (at('-') || digit()) {
            return new Literal(number());
        }
        String name = name();
        if (name.equals("true") || name.equals("false")) {
            return new Literal(Boolean.valueOf(name));
        }
        if (name.equals(SETTING) && at(' ')) {
            while (at(' ')) {
                pos++;
            }
            return new Setting(quoted());
        }
        return new Reference(name);
    }

    private String name() {
        int start = pos;
        if (pos < text.length() && isNameStart(text.charAt(pos))) {
            pos++;
            while (pos < text.length() && isNamePart(text.charAt(pos))) {
                pos++;
            }
        }
        if (pos == start) {
            throw new IllegalArgumentException("a name");
        }
        return text.substring(start, pos);
    }

    private long number() {
        int start = pos;
        if (at('-')) {
            pos++;
        }
        int digits = pos;
        while (digit()) {
            pos++;
        }
        if (pos == digits) {
            throw new IllegalArgumentException("a number");
        }
        try {
            return Long.parseLong(text.substring(start, pos));
        } catch (NumberFormatException _) {
            throw new IllegalArgumentException("a number");
        }
    }

    // a text in quotes, a quote in it written twice
    private String quoted() {
        expect('\'');
        StringBuilder quoted = new StringBuilder();
        while (pos < text.length()) {
            char c = text.charAt(pos);
            if (c == '\'') {
                if (pos + 1 < text.length() && text.charAt(pos + 1) == '\'') {
                    quoted.append(c);
                    pos += 2;
                    continue;
                }
                pos++;
                return quoted.toString();
            }
            quoted.append(c);
            pos++;
        }
        throw new IllegalArgumentException("a quote");
    }

    private boolean at(char c) {
        return pos < text.length() && text.charAt(pos) == c;
    }

    private boolean digit() {
        return pos < text.length() && text.charAt(pos) >= '0' && text.charAt(pos) <= '9';
    }

    private void expect(char c) {
        if (!at(c)) {
            throw new IllegalArgumentException(String.valueOf(c));
        }
        pos++;
    }

    /**
     * Whether a text is a name: an ASCII letter or {@code _}, then ASCII letters, digits, {@code _} and {@code -}.
     *
     * @param text the text
     * @return {@code true} when it is one
     */
    public static boolean isName(String text) {
        if (text == null || text.isEmpty() || !isNameStart(text.charAt(0))) {
            return false;
        }
        return text.chars().skip(1).allMatch(c -> isNamePart((char) c));
    }

    private static boolean isNameStart(char c) {
        return (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || c == '_';
    }

    private static boolean isNamePart(char c) {
        return isNameStart(c) || (c >= '0' && c <= '9') || c == '-';
    }

    /** A text in quotes as a call's argument writes it: a quote twice. */
    public static String quote(String text) {
        return "'" + text.replace("'", "''") + "'";
    }
}
