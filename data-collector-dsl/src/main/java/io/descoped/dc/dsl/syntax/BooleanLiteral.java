package io.descoped.dc.dsl.syntax;

/**
 * A boolean value, <code>true</code> or <code>false</code>.
 *
 * @param span  where it is in the text
 * @param value the boolean
 */
public record BooleanLiteral(Span span, boolean value) implements Value, CallArgument {

    /**
     * The boolean as written.
     *
     * @return <code>true</code> or <code>false</code>
     */
    public String written() {
        return Boolean.toString(value);
    }
}
