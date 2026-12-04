package io.descoped.dc.dsl.syntax;

/**
 * A node of the syntax tree. Every node knows where it is in the text.
 */
public sealed interface SyntaxNode permits SpecificationFile, Sign, Code, Argument, State, Query, Binding, Name,
        IntegerLiteral, DurationLiteral, RawLiteral, Statement, Term, Value, StringPart {

    /**
     * Where the node is in the text.
     *
     * @return the span
     */
    Span span();
}
