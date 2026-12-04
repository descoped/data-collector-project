package io.descoped.dc.dsl.syntax;

import java.util.List;

/**
 * <code>language 'text'</code>, optionally <code>with { binding, ... }</code>: a query in a query language, such as
 * <code>jq '.id'</code>.
 *
 * @param span     where it is in the text
 * @param language the name of the language
 * @param text     the query
 * @param bindings the variables bound into the query, in order; empty without <code>with</code>
 * @param as       the name after <code>as</code>, or {@code null}
 */
public record LanguageTerm(Span span, Name language, RawLiteral text, List<Binding> bindings, Name as) implements Term {

    /**
     * Creates the node; the lists are copied.
     *
     * @param span     where it is in the text
     * @param language the name of the language
     * @param text     the query
     * @param bindings the variables bound into the query, in order; empty without <code>with</code>
     * @param as       the name after <code>as</code>, or {@code null}
     */
    public LanguageTerm {
        bindings = List.copyOf(bindings);
    }
}
