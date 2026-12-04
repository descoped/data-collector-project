package io.descoped.dc.dsl.syntax;

/**
 * <code>keep-pages</code>: keep each complete page.
 *
 * @param span   where it is in the text
 * @param trivia the comments and blank lines around it
 */
public record KeepPages(Span span, Trivia trivia) implements PaginateLine {
}
