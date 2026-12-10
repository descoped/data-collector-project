package io.descoped.dc.dsl.api;

import io.descoped.dc.dsl.syntax.Span;
import io.descoped.dc.dsl.syntax.StringLiteral;
import io.descoped.dc.dsl.syntax.Trivia;


/**
 * <code>certificate "bundle"</code>: the client certificate of every request, in the block of
 * the source.
 *
 * @param span   where it is in the text
 * @param trivia the comments and blank lines around it
 * @param bundle the name of the bundle
 */
public record Certificate(Span span, Trivia trivia, StringLiteral bundle) implements SourceLine {
}
