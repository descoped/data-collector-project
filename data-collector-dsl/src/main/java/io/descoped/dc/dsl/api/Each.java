package io.descoped.dc.dsl.api;

import io.descoped.dc.dsl.syntax.Leading;
import io.descoped.dc.dsl.syntax.Span;
import io.descoped.dc.dsl.syntax.Trivia;

import java.util.List;

/**
 * <code>each query { step... }</code>: run the steps for every part of the current document.
 *
 * @param span   where it is in the text
 * @param trivia the comments and blank lines around it
 * @param query  the query that gives the parts
 * @param steps  the steps, in order
 * @param close  the comments and blank lines before its closing <code>}</code>
 */
public record Each(Span span, Trivia trivia, Query query, List<Step> steps, Leading close) implements Step {

    /**
     * Creates the node; the lists are copied.
     *
     * @param span   where it is in the text
     * @param trivia the comments and blank lines around it
     * @param query  the query that gives the parts
     * @param steps  the steps, in order
     * @param close  the comments and blank lines before its closing <code>}</code>
     */
    public Each {
        steps = List.copyOf(steps);
    }
}
