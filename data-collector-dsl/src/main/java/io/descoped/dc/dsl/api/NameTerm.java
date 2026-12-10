package io.descoped.dc.dsl.api;

import io.descoped.dc.dsl.syntax.Name;
import io.descoped.dc.dsl.syntax.Span;


/**
 * A name as a term of a query: the value of that name, such as <code>key</code>, the key of an item.
 *
 * @param span where it is in the text
 * @param name the name
 */
public record NameTerm(Span span, Name name) implements Term {
}
