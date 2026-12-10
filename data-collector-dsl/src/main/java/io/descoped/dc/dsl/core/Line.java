package io.descoped.dc.dsl.core;

import io.descoped.dc.dsl.syntax.BooleanLiteral;
import io.descoped.dc.dsl.syntax.CallArgument;
import io.descoped.dc.dsl.syntax.CallValue;
import io.descoped.dc.dsl.syntax.IntegerLiteral;
import io.descoped.dc.dsl.syntax.Name;
import io.descoped.dc.dsl.syntax.RawLiteral;
import io.descoped.dc.dsl.syntax.SecretValue;
import io.descoped.dc.dsl.syntax.SettingValue;
import io.descoped.dc.dsl.syntax.StringLiteral;
import io.descoped.dc.dsl.syntax.Value;

import java.util.List;

/**
 * One statement's tokens as one line, or more for the layouts that break one; it counts the tokens as the parser does.
 * The printing of each feature builds its statements as lines and gives them to the {@link Printer}.
 */
public final class Line {

    /** The indent of one level. */
    static final String INDENT = "  ";

    /** The token that opens a block. */
    public static final String OPEN = "{";

    /** The sign of an assignment. */
    public static final String EQUALS = "=";

    /** The separator of a list. */
    public static final String COMMA = ",";

    private final StringBuilder text = new StringBuilder();
    private int tokens;
    private boolean lineStart = true;

    /**
     * A token, one space after the one before it on its line.
     *
     * @param token the token
     * @return this line
     */
    public Line word(String token) {
        if (!lineStart) {
            text.append(' ');
        }
        return tight(token);
    }

    /**
     * A token right after the one before it.
     *
     * @param token the token
     * @return this line
     */
    public Line tight(String token) {
        text.append(token);
        lineStart = false;
        tokens++;
        return this;
    }

    /**
     * A token followed by spaces up to the width.
     *
     * @param token the token
     * @param width the width
     * @return this line
     */
    public Line padded(String token, int width) {
        word(token);
        text.repeat(' ', Math.max(0, width - token.length()));
        return this;
    }

    /**
     * A name, as it is written.
     *
     * @param name the name
     * @return this line
     */
    public Line name(Name name) {
        return word(name.written());
    }

    /**
     * A line break and the indent of a level.
     *
     * @param level the level
     * @return this line
     */
    public Line breakLine(int level) {
        text.append('\n').append(INDENT.repeat(level));
        lineStart = true;
        return this;
    }

    /**
     * A value.
     *
     * @param value the value
     * @return this line
     */
    public Line value(Value value) {
        return switch (value) {
            case StringLiteral string -> word(string.written());
            case IntegerLiteral number -> word(number.written());
            case BooleanLiteral bool -> word(bool.written());
            case SettingValue setting -> word("setting").word(setting.name().written());
            case SecretValue secret -> word("secret").word(secret.name().written());
            case CallValue call -> call(call);
        };
    }

    /** A call, <code>provider.function(a, b)</code>: no space around the dot and in the parentheses. */
    private Line call(CallValue call) {
        name(call.provider()).tight(".").tight(call.function().written()).tight("(");
        List<CallArgument> arguments = call.arguments();
        for (int i = 0; i < arguments.size(); i++) {
            String argument = switch (arguments.get(i)) {
                case Name name -> name.written();
                case RawLiteral raw -> raw.written();
                case IntegerLiteral number -> number.written();
                case BooleanLiteral bool -> bool.written();
                case SettingValue _ -> null;
            };
            if (i > 0) {
                tight(COMMA);
            }
            boolean tight = i == 0;
            if (argument == null) {
                SettingValue setting = (SettingValue) arguments.get(i);
                if (tight) {
                    tight("setting");
                } else {
                    word("setting");
                }
                word(setting.name().written());
            } else if (tight) {
                tight(argument);
            } else {
                word(argument);
            }
        }
        return tight(")");
    }

    /**
     * The names of a list, separated by commas, after a keyword; nothing is added for an empty list.
     *
     * @param keyword the keyword
     * @param names   the names
     * @return this line
     */
    public Line names(String keyword, List<Name> names) {
        for (int i = 0; i < names.size(); i++) {
            if (i == 0) {
                word(keyword);
            } else {
                tight(COMMA);
            }
            name(names.get(i));
        }
        return this;
    }

    /**
     * The text of the line, which may run over several lines.
     *
     * @return the text
     */
    String text() {
        return text.toString();
    }

    /**
     * The tokens counted so far.
     *
     * @return the count
     */
    int tokens() {
        return tokens;
    }
}
