/**
 * The text language of specifications: {@link io.descoped.dc.dsl.SpecificationParser} reads a text into a syntax
 * tree ({@code io.descoped.dc.dsl.syntax}) that keeps the comments and blank lines, and reports the mistakes in the
 * text as diagnostics.
 */
module io.descoped.dc.dsl {
    // The diagnostics of a parse are io.descoped.dc.api.plan.Diagnostic.
    requires transitive io.descoped.dc.api;

    exports io.descoped.dc.dsl;
    exports io.descoped.dc.dsl.syntax;
}
