package io.descoped.dc.dsl.api;

import io.descoped.dc.dsl.syntax.Name;
import io.descoped.dc.dsl.syntax.Span;
import io.descoped.dc.dsl.syntax.Trivia;
import io.descoped.dc.dsl.syntax.Value;


/**
 * <code>start name = value</code>, or <code>start name = get url query</code>: the paging value of the first page of a
 * feed, written as a value, or read by a query from the answer to a <code>get</code> of a URL. A value, or a URL with
 * its query.
 *
 * @param span   where it is in the text
 * @param trivia the comments and blank lines around it
 * @param name   the name of the paging value
 * @param value  the value, or {@code null} for a request
 * @param url    the URL of the request, or {@code null} for a value
 * @param query  the query of the request, or {@code null} for a value
 */
public record Start(Span span, Trivia trivia, Name name, Value value, Value url, Query query) implements FeedLine {
}
