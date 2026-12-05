package io.descoped.dc.core.el;

/**
 * The built-in expression functions {@code cast}: a value to a number. Each reads the text of its value, as
 * {@link ValueText} writes it, so a text and a number are cast the same way: {@code toLong("5")} and {@code toLong(5)}
 * are both {@code 5}.
 */
public class ELCast {

    // the JDK's message of a string that is not a number holds the string, which may be a secret; this one says only
    // what the string is not
    private static final String NOT = "The text is not a number of the type ";

    /**
     * Creates the functions; expressions call them on the instance bound in the context.
     */
    public ELCast() {
        // no state
    }

    /**
     * Reads a value as {@code Float}.
     *
     * @param value the value: a text, or a number
     * @return the value, or {@code null} if the value is {@code null}
     * @throws NumberFormatException if the text of the value is not a number of the type; its message does not hold
     *                               the text
     */
    public Float toFloat(Object value) {
        if (value == null) {
            return null;
        }
        try {
            return Float.valueOf(ValueText.of(value));
        } catch (NumberFormatException _) {
            throw new NumberFormatException(NOT + "Float");
        }
    }

    /**
     * Reads a value as {@code Double}.
     *
     * @param value the value: a text, or a number
     * @return the value, or {@code null} if the value is {@code null}
     * @throws NumberFormatException if the text of the value is not a number of the type; its message does not hold
     *                               the text
     */
    public Double toDouble(Object value) {
        if (value == null) {
            return null;
        }
        try {
            return Double.valueOf(ValueText.of(value));
        } catch (NumberFormatException _) {
            throw new NumberFormatException(NOT + "Double");
        }
    }

    /**
     * Reads a value as {@code Integer}.
     *
     * @param value the value: a text, or a number
     * @return the value, or {@code null} if the value is {@code null}
     * @throws NumberFormatException if the text of the value is not a number of the type; its message does not hold
     *                               the text
     */
    public Integer toInteger(Object value) {
        if (value == null) {
            return null;
        }
        try {
            return Integer.valueOf(ValueText.of(value));
        } catch (NumberFormatException _) {
            throw new NumberFormatException(NOT + "Integer");
        }
    }

    /**
     * Reads a value as {@code Long}.
     *
     * @param value the value: a text, or a number
     * @return the value, or {@code null} if the value is {@code null}
     * @throws NumberFormatException if the text of the value is not a number of the type; its message does not hold
     *                               the text
     */
    public Long toLong(Object value) {
        if (value == null) {
            return null;
        }
        try {
            return Long.valueOf(ValueText.of(value));
        } catch (NumberFormatException _) {
            throw new NumberFormatException(NOT + "Long");
        }
    }
}
