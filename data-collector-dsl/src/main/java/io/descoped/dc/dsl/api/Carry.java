package io.descoped.dc.dsl.api;

import io.descoped.dc.dsl.syntax.Name;
import io.descoped.dc.dsl.syntax.Span;
import io.descoped.dc.dsl.syntax.Trivia;

/**
 * <code>carry name = query</code>: a value a pass of a feed ends with, read on the page where it ends, which the next
 * pass starts from.
 *
 * @param span   where it is in the text
 * @param trivia the comments and blank lines around it
 * @param name   the name of the value: the paging value or a parameter of the specification
 * @param query  the query that reads it
 */
public record Carry(Span span, Trivia trivia, Name name, Query query) implements FeedLine {
}
