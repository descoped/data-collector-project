package io.descoped.dc.core.el;

/**
 * The built-in expression functions {@code cast}: string to number conversions.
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
     * Parses a string as {@code Float}.
     *
     * @param value the string
     * @return the value, or {@code null} if the string is {@code null}
     * @throws NumberFormatException if the string is not a number of the type; its message does not hold the string
     */
    public Float toFloat(String value) {
        if (value == null) {
            return null;
        }
        try {
            return Float.valueOf(value);
        } catch (NumberFormatException _) {
            throw new NumberFormatException(NOT + "Float");
        }
    }

    /**
     * Parses a string as {@code Double}.
     *
     * @param value the string
     * @return the value, or {@code null} if the string is {@code null}
     * @throws NumberFormatException if the string is not a number of the type; its message does not hold the string
     */
    public Double toDouble(String value) {
        if (value == null) {
            return null;
        }
        try {
            return Double.valueOf(value);
        } catch (NumberFormatException _) {
            throw new NumberFormatException(NOT + "Double");
        }
    }

    /**
     * Parses a string as {@code Integer}.
     *
     * @param value the string
     * @return the value, or {@code null} if the string is {@code null}
     * @throws NumberFormatException if the string is not a number of the type; its message does not hold the string
     */
    public Integer toInteger(String value) {
        if (value == null) {
            return null;
        }
        try {
            return Integer.valueOf(value);
        } catch (NumberFormatException _) {
            throw new NumberFormatException(NOT + "Integer");
        }
    }

    /**
     * Parses a string as {@code Long}.
     *
     * @param value the string
     * @return the value, or {@code null} if the string is {@code null}
     * @throws NumberFormatException if the string is not a number of the type; its message does not hold the string
     */
    public Long toLong(String value) {
        if (value == null) {
            return null;
        }
        try {
            return Long.valueOf(value);
        } catch (NumberFormatException _) {
            throw new NumberFormatException(NOT + "Long");
        }
    }
}
