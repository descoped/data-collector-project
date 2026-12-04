package io.descoped.dc.dsl.syntax;

/**
 * A whole file: its specification and what follows it.
 *
 * @param span          where it is in the text
 * @param specification the specification, or {@code null} when the text has none
 * @param end           the comments and blank lines after the specification, up to the end of the file
 */
public record SpecificationFile(Span span, Specification specification, Leading end) implements SyntaxNode {
}
