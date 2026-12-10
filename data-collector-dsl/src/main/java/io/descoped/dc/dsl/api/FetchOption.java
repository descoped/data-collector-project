package io.descoped.dc.dsl.api;

import io.descoped.dc.dsl.syntax.CallArgument;
import io.descoped.dc.dsl.syntax.Name;
import io.descoped.dc.dsl.syntax.Span;
import io.descoped.dc.dsl.syntax.SyntaxNode;


/**
 * <code>name = value</code> of a fetcher, the value a name, a raw literal, a whole number, <code>true</code>,
 * <code>false</code> or a setting; or <code>name</code> alone, which gives the option the value of the same name.
 *
 * @param span  where it is in the text
 * @param name  the name of the option
 * @param value the value, or {@code null} for a name alone
 */
public record FetchOption(Span span, Name name, CallArgument value) implements SyntaxNode {
}
