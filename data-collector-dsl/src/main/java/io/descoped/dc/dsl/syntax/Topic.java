package io.descoped.dc.dsl.syntax;

/**
 * <code>topic "t"</code>: where the stream goes.
 *
 * @param span   where it is in the text
 * @param trivia the comments and blank lines around it
 * @param topic  the topic
 */
public record Topic(Span span, Trivia trivia, StringLiteral topic) implements Header {
}
