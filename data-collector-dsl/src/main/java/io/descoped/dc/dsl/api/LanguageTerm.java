package io.descoped.dc.dsl.api;

import io.descoped.dc.dsl.syntax.Name;
import io.descoped.dc.dsl.syntax.RawLiteral;
import io.descoped.dc.dsl.syntax.Span;

import java.util.List;

/**
 * <code>language 'text'</code>, optionally <code>with { binding, ... }</code>: a query in a query language, such as
 * <code>jq '.id'</code>.
 *
 * @param span     where it is in the text
 * @param language the name of the language
 * @param text     the query
 * @param bindings the variables bound into the query, in order; empty without <code>with</code>
 */
public record LanguageTerm(Span span, Name language, RawLiteral text, List<Binding> bindings) implements Term {

    /**
     * Creates the node; the lists are copied.
     *
     * @param span     where it is in the text
     * @param language the name of the language
     * @param text     the query
     * @param bindings the variables bound into the query, in order; empty without <code>with</code>
     */
    public LanguageTerm {
        bindings = List.copyOf(bindings);
    }
}
