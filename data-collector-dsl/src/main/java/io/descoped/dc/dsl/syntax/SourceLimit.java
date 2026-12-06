package io.descoped.dc.dsl.syntax;

/**
 * <code>at most count at once</code>, <code>at most count per second</code> or <code>at most count per minute</code>:
 * what the source allows, in the block of the source.
 *
 * @param span   where it is in the text
 * @param trivia the comments and blank lines around it
 * @param count  the most requests
 * @param kind   what the limit counts
 */
public record SourceLimit(Span span, Trivia trivia, IntegerLiteral count, LimitKind kind) implements SourceLine {
}
