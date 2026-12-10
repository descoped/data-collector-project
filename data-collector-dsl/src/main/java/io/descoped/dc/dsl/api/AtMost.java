package io.descoped.dc.dsl.api;

import io.descoped.dc.dsl.syntax.IntegerLiteral;
import io.descoped.dc.dsl.syntax.Span;
import io.descoped.dc.dsl.syntax.Trivia;


/**
 * <code>at most count at once</code>, <code>at most count per second</code> or <code>at most count per minute</code>:
 * what a host allows, in a <code>limits</code> block.
 *
 * @param span   where it is in the text
 * @param trivia the comments and blank lines around it
 * @param count  the most requests
 * @param kind   what the limit counts
 */
public record AtMost(Span span, Trivia trivia, IntegerLiteral count, LimitKind kind) implements LimitLine {
}
