package io.descoped.dc.dsl.api;

import io.descoped.dc.dsl.syntax.Span;
import io.descoped.dc.dsl.syntax.SyntaxNode;

import java.util.List;

/**
 * <code>term | term ...</code>: a query on the current document.
 *
 * @param span  where it is in the text
 * @param terms the terms, in order
 */
public record Query(Span span, List<Term> terms) implements SyntaxNode {

    /**
     * Creates the node; the lists are copied.
     *
     * @param span  where it is in the text
     * @param terms the terms, in order
     */
    public Query {
        terms = List.copyOf(terms);
    }
}
