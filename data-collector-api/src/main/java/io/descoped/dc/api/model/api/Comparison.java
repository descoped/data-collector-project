package io.descoped.dc.api.model.api;

/**
 * How the two values of a {@link Stop} compare.
 */
public enum Comparison {

    /**
     * {@code =}: the values are equal.
     */
    EQUAL("="),

    /**
     * {@code !=}: the values are not equal.
     */
    NOT_EQUAL("!="),

    /**
     * {@code <}: the left value is less than the right.
     */
    LESS("<"),

    /**
     * {@code <=}: the left value is less than or equal to the right.
     */
    LESS_OR_EQUAL("<="),

    /**
     * {@code >}: the left value is greater than the right.
     */
    GREATER(">"),

    /**
     * {@code >=}: the left value is greater than or equal to the right.
     */
    GREATER_OR_EQUAL(">=");

    private final String sign;

    Comparison(String sign) {
        this.sign = sign;
    }

    /**
     * The sign the text writes it with.
     *
     * @return the sign
     */
    public String sign() {
        return sign;
    }

    /**
     * The comparison a sign writes.
     *
     * @param sign the sign
     * @return the comparison, or {@code null} when the sign is none
     */
    public static Comparison of(String sign) {
        for (Comparison comparison : values()) {
            if (comparison.sign.equals(sign)) {
                return comparison;
            }
        }
        return null;
    }
}
