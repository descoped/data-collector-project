package io.descoped.dc.dsl.syntax;

/**
 * A raw literal, <code>'...'</code>, which holds a query. Nothing in it is an escape but <code>''</code>, a quote.
 *
 * @param span    where it is in the text
 * @param written the literal as written, with its quotes and with <code>''</code> for a quote
 * @param text    the query: without the quotes, and with one quote for each <code>''</code>
 */
public record RawLiteral(Span span, String written, String text) implements CallArgument {
}
