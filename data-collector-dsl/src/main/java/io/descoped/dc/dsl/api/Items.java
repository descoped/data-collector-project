package io.descoped.dc.dsl.api;

import io.descoped.dc.dsl.syntax.Leading;
import io.descoped.dc.dsl.syntax.Span;
import io.descoped.dc.dsl.syntax.Trivia;

import java.util.List;

/**
 * <code>items query key query { var... step... }</code>: split the answer into items.
 *
 * @param span      where it is in the text
 * @param trivia    the comments and blank lines around it
 * @param split     the query that splits the answer
 * @param key       the query that gives an item's position, or {@code null} after a mistake
 * @param variables the <code>var</code> lines, in order
 * @param steps     the steps, in order
 * @param close     the comments and blank lines before its closing <code>}</code>
 */
public record Items(Span span, Trivia trivia, Query split, Query key, List<ItemVariable> variables, List<Step> steps,
        Leading close)
        implements Step {

    /**
     * Creates the node; the lists are copied.
     *
     * @param span      where it is in the text
     * @param trivia    the comments and blank lines around it
     * @param split     the query that splits the answer
     * @param key       the query that gives an item's position, or {@code null} after a mistake
     * @param variables the <code>var</code> lines, in order
     * @param steps     the steps, in order
     * @param close     the comments and blank lines before its closing <code>}</code>
     */
    public Items {
        variables = List.copyOf(variables);
        steps = List.copyOf(steps);
    }
}
