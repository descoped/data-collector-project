package io.descoped.dc.dsl.api;

import io.descoped.dc.dsl.syntax.Span;


/**
 * <code>xml-items</code>: the children of an XML root, read as a stream.
 *
 * @param span where it is in the text
 */
public record XmlItemsTerm(Span span) implements Term {
}
