package io.descoped.dc.dsl.syntax;

/**
 * <code>cursor name = variable</code>: the page reads the cursor as the name; the variable is what <code>next</code>
 * writes.
 *
 * @param span     where it is in the text
 * @param trivia   the comments and blank lines around it
 * @param name     the name the page reads
 * @param variable the variable
 */
public record Cursor(Span span, Trivia trivia, Name name, Name variable) implements PaginateLine {
}
