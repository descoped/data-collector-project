/**
 * The text language of specifications: {@link io.descoped.dc.dsl.SpecificationParser} reads a text into a syntax
 * tree ({@code io.descoped.dc.dsl.syntax}) that keeps the comments and blank lines, and reports the mistakes in the
 * text as {@link io.descoped.dc.dsl.SyntaxDiagnostic}s; {@link io.descoped.dc.dsl.SpecificationFormatter} prints a
 * text in one fixed layout. The language is a core and features, each with its version
 * ({@code io.descoped.dc.dsl.language}): the parser reads the tables of the core and of {@code api}, each word
 * declared as data. The module stands alone: it requires nothing but {@code java.base}, and knows nothing of
 * the model, the plan or the engine of the Data Collector.
 */
module io.descoped.dc.dsl {
    exports io.descoped.dc.dsl;
    exports io.descoped.dc.dsl.language;
    exports io.descoped.dc.dsl.syntax;
}
