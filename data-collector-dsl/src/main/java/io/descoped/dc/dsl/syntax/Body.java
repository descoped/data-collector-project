package io.descoped.dc.dsl.syntax;

/**
 * <code>body form value</code> or <code>body text value</code>, optionally with <code>sign identity as name</code>: the
 * body of the request.
 *
 * @param span     where it is in the text
 * @param trivia   the comments and blank lines around it
 * @param encoding how the body is encoded
 * @param sign     the signing of a JWT grant, or {@code null}
 * @param value    the body
 */
public record Body(Span span, Trivia trivia, BodyEncoding encoding, Sign sign, Value value) implements RequestLine {
}
