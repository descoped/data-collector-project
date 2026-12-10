/**
 * The text language of specifications: {@link io.descoped.dc.dsl.SpecificationParser} reads a text into a syntax
 * tree ({@code io.descoped.dc.dsl.syntax}) that keeps the comments and blank lines, and reports the mistakes in the
 * text as {@link io.descoped.dc.dsl.syntax.SyntaxDiagnostic}s; {@link io.descoped.dc.dsl.SpecificationFormatter}
 * prints a text in one fixed layout. The language is a core and features, each with its version
 * ({@code io.descoped.dc.dsl.language}): the parser reads the tables of the core and of the domains, each word
 * declared as data. A package for each feature ({@code api}, {@code crawl}, {@code journey}, {@code auth}) holds its
 * table, its grammar, its printing and the records of its words; {@code connector} holds the one grammar and printing
 * of every connector, a feature a plug-in brings whose words the parser reads by their tables;
 * {@code io.descoped.dc.dsl.core}, which is not exported, holds what every feature shares. The module stands alone:
 * it requires nothing but {@code java.base}, and knows nothing of the model, the plan or the engine of the Data
 * Collector.
 */
module io.descoped.dc.dsl {
    exports io.descoped.dc.dsl;
    exports io.descoped.dc.dsl.api;
    exports io.descoped.dc.dsl.auth;
    exports io.descoped.dc.dsl.connector;
    exports io.descoped.dc.dsl.crawl;
    exports io.descoped.dc.dsl.journey;
    exports io.descoped.dc.dsl.language;
    exports io.descoped.dc.dsl.syntax;
}
