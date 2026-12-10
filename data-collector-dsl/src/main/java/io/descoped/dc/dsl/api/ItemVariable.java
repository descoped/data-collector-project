package io.descoped.dc.dsl.api;

import io.descoped.dc.dsl.syntax.Name;
import io.descoped.dc.dsl.syntax.Span;
import io.descoped.dc.dsl.syntax.Statement;
import io.descoped.dc.dsl.syntax.Trivia;


/**
 * <code>var name = query</code> at the start of an items block: a variable read from the item.
 *
 * @param span   where it is in the text
 * @param trivia the comments and blank lines around it
 * @param name   the name of the variable
 * @param query  the query
 */
public record ItemVariable(Span span, Trivia trivia, Name name, Query query) implements Statement {
}
