package io.descoped.dc.dsl.api;

import io.descoped.dc.dsl.syntax.RequestLine;
import io.descoped.dc.dsl.syntax.Span;
import io.descoped.dc.dsl.syntax.Trivia;
import io.descoped.dc.dsl.syntax.Value;


/**
 * <code>body form value</code> or <code>body text value</code>: the body of the request.
 *
 * @param span     where it is in the text
 * @param trivia   the comments and blank lines around it
 * @param encoding how the body is encoded
 * @param value    the body
 */
public record Body(Span span, Trivia trivia, BodyEncoding encoding, Value value) implements RequestLine {
}
