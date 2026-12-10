/**
 * The language as data: the tables of the core and of each feature ({@link io.descoped.dc.dsl.language.Feature},
 * {@link io.descoped.dc.dsl.language.Word}, {@link io.descoped.dc.dsl.language.Block},
 * {@link io.descoped.dc.dsl.language.Part}), the language that collects them
 * ({@link io.descoped.dc.dsl.language.Language}, which names no feature: {@code io.descoped.dc.dsl.BuiltIn} makes the
 * language of the built-in ones), the codes of the diagnostics ({@link io.descoped.dc.dsl.language.SyntaxCodes},
 * {@link io.descoped.dc.dsl.language.SpecCodes}), and what is written from the tables: the JSON document of a feature,
 * its Markdown tables and the TextMate grammar.
 */
package io.descoped.dc.dsl.language;
