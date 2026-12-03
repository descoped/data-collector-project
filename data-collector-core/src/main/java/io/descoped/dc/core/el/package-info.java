/**
 * The expression language of specifications: JEXL expressions ({@code ${...}}) parsed once per run by
 * {@link io.descoped.dc.core.el.ExpressionCompiler} and evaluated in a sandbox, with the built-in functions
 * {@code cast}, {@code convert} and {@code contentStream} and the registered
 * {@link io.descoped.dc.api.el.ExpressionFunctions}. The module does not export this package; it exports it to JEXL
 * only, which calls the built-in functions reflectively.
 */
package io.descoped.dc.core.el;
