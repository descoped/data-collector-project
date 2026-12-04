package io.descoped.dc.dsl.syntax;

/**
 * <code>name = query</code> in a call.
 *
 * @param span  where it is in the text
 * @param name  the name
 * @param query the query
 */
public record Argument(Span span, Name name, Query query) implements SyntaxNode {
}
