package io.descoped.dc.dsl.syntax;

/**
 * A node of the syntax tree. Every node knows where it is in the text.
 */
public sealed interface SyntaxNode permits SpecificationFile, Code, Argument, State, Query, Binding,
        DurationLiteral, Statement, Term, Value, StringPart, CallArgument, Offset,
        FeatureUse, VersionLiteral, SignerArgument, FetchOption, SitemapSource {

    /**
     * Where the node is in the text.
     *
     * @return the span
     */
    Span span();
}
