package io.descoped.dc.dsl.syntax;

import java.util.List;

/**
 * A string, <code>"..."</code>: text with names and calls in it, each <code>${...}</code>.
 *
 * @param span    where it is in the text
 * @param written the string as written, with its quotes and its escapes
 * @param parts   its text and its placeholders, in order
 */
public record StringLiteral(Span span, String written, List<StringPart> parts) implements Value {

    /**
     * Creates the node; the lists are copied.
     *
     * @param span    where it is in the text
     * @param written the string as written, with its quotes and its escapes
     * @param parts   its text and its placeholders, in order
     */
    public StringLiteral {
        parts = List.copyOf(parts);
    }
}
