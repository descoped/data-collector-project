package io.descoped.dc.dsl.api;

import io.descoped.dc.dsl.syntax.Name;
import io.descoped.dc.dsl.syntax.Span;
import io.descoped.dc.dsl.syntax.Statement;
import io.descoped.dc.dsl.syntax.Trivia;
import io.descoped.dc.dsl.syntax.Value;


/**
 * <code>name = value</code> in the <code>with</code> block of a store.
 *
 * @param span   where it is in the text
 * @param trivia the comments and blank lines around it
 * @param name   the name
 * @param value  the value
 */
public record StateEntry(Span span, Trivia trivia, Name name, Value value) implements Statement {
}
