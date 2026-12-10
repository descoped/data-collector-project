package io.descoped.dc.dsl.api;

import io.descoped.dc.dsl.syntax.Span;


/**
 * <code>body</code>: the whole answer as text.
 *
 * @param span where it is in the text
 */
public record BodyTerm(Span span) implements Term {
}
