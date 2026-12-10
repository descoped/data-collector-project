package io.descoped.dc.dsl.api;

import io.descoped.dc.dsl.syntax.Name;
import io.descoped.dc.dsl.syntax.Span;
import io.descoped.dc.dsl.syntax.SyntaxNode;


/**
 * <code>name</code> or <code>name = variable</code> in the <code>with</code> of a query: a variable bound into the
 * query.
 *
 * @param span     where it is in the text
 * @param name     the name the query reads
 * @param variable the variable bound to it, or {@code null} when it is the name itself
 */
public record Binding(Span span, Name name, Name variable) implements SyntaxNode {
}
