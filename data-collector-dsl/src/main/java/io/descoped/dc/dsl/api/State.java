package io.descoped.dc.dsl.api;

import io.descoped.dc.dsl.syntax.Leading;
import io.descoped.dc.dsl.syntax.Span;
import io.descoped.dc.dsl.syntax.SyntaxNode;

import java.util.List;

/**
 * <code>with { name = value ... }</code> after a store.
 *
 * @param span    where it is in the text
 * @param entries the entries, in order
 * @param close   the comments and blank lines before its closing <code>}</code>
 */
public record State(Span span, List<StateEntry> entries, Leading close) implements SyntaxNode {

    /**
     * Creates the node; the lists are copied.
     *
     * @param span    where it is in the text
     * @param entries the entries, in order
     * @param close   the comments and blank lines before its closing <code>}</code>
     */
    public State {
        entries = List.copyOf(entries);
    }
}
