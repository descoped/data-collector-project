package io.descoped.dc.dsl.api;

import io.descoped.dc.dsl.syntax.Span;
import io.descoped.dc.dsl.syntax.Trivia;


/**
 * <code>stop when query comparison query</code>: the feed ends at a page when the two values compare so.
 *
 * @param span       where it is in the text
 * @param trivia     the comments and blank lines around it
 * @param left       the query on the left
 * @param comparison the comparison
 * @param right      the query on the right
 */
public record Stop(Span span, Trivia trivia, Query left, Comparison comparison, Query right) implements FeedLine {
}
