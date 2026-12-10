/**
 * Reads and formats the text language of specifications: {@link io.descoped.dc.dsl.SpecificationParser} gives the
 * syntax tree of a text and the mistakes in it, as {@link io.descoped.dc.dsl.syntax.SyntaxDiagnostic}s with the codes of
 * {@link io.descoped.dc.dsl.language.SyntaxCodes}, and {@link io.descoped.dc.dsl.SpecificationFormatter} prints a text without
 * mistakes in one fixed layout. A caller that needs another diagnostic type maps each one to it.
 */
package io.descoped.dc.dsl;
