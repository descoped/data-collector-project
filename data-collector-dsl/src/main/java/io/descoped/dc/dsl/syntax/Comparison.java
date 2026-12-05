package io.descoped.dc.dsl.syntax;

/**
 * The comparison of a <code>stop when</code> line.
 */
public enum Comparison {
    /**
     * <code>=</code>.
     */
    EQUAL("="),
    /**
     * <code>!=</code>.
     */
    NOT_EQUAL("!="),
    /**
     * <code>&lt;</code>.
     */
    LESS("<"),
    /**
     * <code>&lt;=</code>.
     */
    LESS_OR_EQUAL("<="),
    /**
     * <code>&gt;</code>.
     */
    GREATER(">"),
    /**
     * <code>&gt;=</code>.
     */
    GREATER_OR_EQUAL(">=");

    private final String sign;

    Comparison(String sign) {
        this.sign = sign;
    }

    /**
     * The sign as written.
     *
     * @return the sign
     */
    public String sign() {
        return sign;
    }

    /**
     * The comparison of a sign.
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
