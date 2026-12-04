/**
 * The syntax tree of a specification written in the text language: sealed interfaces and records, one kind for each
 * production of the grammar that carries meaning. Every node knows where it is in the text ({@link
 * io.descoped.dc.dsl.syntax.Span}). Every statement keeps the comments and blank lines around it ({@link
 * io.descoped.dc.dsl.syntax.Trivia}), and every block the ones before its closing brace, so that nothing an author
 * wrote is lost but the layout inside a statement. A value keeps what the author wrote and gives its cooked form too.
 * The tree is plain data.
 */
package io.descoped.dc.dsl.syntax;
