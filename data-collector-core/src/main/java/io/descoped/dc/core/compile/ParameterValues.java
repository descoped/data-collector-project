package io.descoped.dc.core.compile;

import io.descoped.dc.api.model.Literal;
import io.descoped.dc.api.model.Value;

/**
 * A value a task gives for a parameter of a specification, as text, read as the type of the parameter's default: a
 * whole number for a default that is one, {@code true} or {@code false} for a default that is a boolean, and the text
 * as it is for any other default. A given value is never evaluated: a text that holds <code>${...}</code> is that
 * text.
 */
public final class ParameterValues {

    private ParameterValues() {
    }

    /**
     * The value of a parameter given as text, with the type of its default.
     *
     * @param defaultValue the parameter's default
     * @param text         the value given
     * @return a {@code Long}, a {@code Boolean} or the text
     * @throws IllegalArgumentException when the text does not read as the type; the message says the type, never the
     *                                  text
     */
    public static Object typed(Value defaultValue, String text) {
        String type = type(defaultValue);
        if (type == null) {
            return text;
        }
        Object read = read(defaultValue, text == null ? "" : text.strip());
        if (read == null) {
            throw new IllegalArgumentException("takes " + type);
        }
        return read;
    }

    /**
     * What a value given for a parameter must read as, by its default.
     *
     * @param defaultValue the parameter's default
     * @return "a whole number", "true or false", or {@code null} for any text
     */
    static String type(Value defaultValue) {
        if (defaultValue instanceof Literal literal) {
            return literal.value() instanceof Long ? "a whole number" : "true or false";
        }
        return null;
    }

    private static Object read(Value defaultValue, String text) {
        if (((Literal) defaultValue).value() instanceof Long) {
            try {
                return Long.parseLong(text);
            } catch (NumberFormatException _) {
                return null;
            }
        }
        return switch (text) {
            case "true" -> Boolean.TRUE;
            case "false" -> Boolean.FALSE;
            default -> null;
        };
    }
}
