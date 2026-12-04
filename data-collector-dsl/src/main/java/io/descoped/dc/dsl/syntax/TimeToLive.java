package io.descoped.dc.dsl.syntax;

/**
 * <code>ttl value</code> in an identity: the time to live of the grant, in seconds.
 *
 * @param span   where it is in the text
 * @param trivia the comments and blank lines around it
 * @param value  the time to live
 */
public record TimeToLive(Span span, Trivia trivia, Value value) implements JwtLine {
}
