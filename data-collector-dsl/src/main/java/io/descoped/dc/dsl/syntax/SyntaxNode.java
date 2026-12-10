package io.descoped.dc.dsl.syntax;

import io.descoped.dc.dsl.api.Argument;
import io.descoped.dc.dsl.api.Binding;
import io.descoped.dc.dsl.api.Code;
import io.descoped.dc.dsl.api.FetchOption;
import io.descoped.dc.dsl.api.Offset;
import io.descoped.dc.dsl.api.Query;
import io.descoped.dc.dsl.api.SignerArgument;
import io.descoped.dc.dsl.api.State;
import io.descoped.dc.dsl.api.Term;
import io.descoped.dc.dsl.crawl.SitemapSource;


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
