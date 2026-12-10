/**
 * What every feature shares: the lexer, the parser of the core (the file, the specification, its {@code uses} line,
 * blocks and values, recovery and comments) and the printer with the layout of lines and blocks. A feature plugs into
 * them through {@link io.descoped.dc.dsl.core.Grammar}, which parses the statements of its words, and
 * {@link io.descoped.dc.dsl.core.FeaturePrinting}, which prints them; {@link io.descoped.dc.dsl.core.Grammars} makes
 * the grammars of a language for one parser. This package names no feature and is not exported: the features and the
 * composition in {@code io.descoped.dc.dsl.BuiltIn} are its callers.
 */
package io.descoped.dc.dsl.core;
