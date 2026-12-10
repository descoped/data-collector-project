package io.descoped.dc.dsl.api;

import io.descoped.dc.dsl.syntax.Name;
import io.descoped.dc.dsl.syntax.Span;
import io.descoped.dc.dsl.syntax.SyntaxNode;


/**
 * <code>name = query</code> in a call, or <code>name</code> alone, which gives the parameter the value of the same
 * name.
 *
 * @param span  where it is in the text
 * @param name  the name
 * @param query the query, or {@code null} for a name alone
 */
public record Argument(Span span, Name name, Query query) implements SyntaxNode {
}
