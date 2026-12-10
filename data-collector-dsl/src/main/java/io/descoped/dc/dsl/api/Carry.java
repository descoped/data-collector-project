package io.descoped.dc.dsl.api;

import io.descoped.dc.dsl.syntax.Name;
import io.descoped.dc.dsl.syntax.Span;
import io.descoped.dc.dsl.syntax.Trivia;

/**
 * <code>carry name = query</code> or <code>carry name = started ...</code>: a value a pass of a feed ends with, read on
 * the page where it ends or the time the pass started, which the next pass starts from. One of the query and the time
 * is given.
 *
 * @param span    where it is in the text
 * @param trivia  the comments and blank lines around it
 * @param name    the name of the value: the paging value or a parameter of the specification
 * @param query   the query that reads it, or {@code null} for a time
 * @param started the time it is, or {@code null} for a query
 */
public record Carry(Span span, Trivia trivia, Name name, Query query, Started started) implements FeedLine {
}
