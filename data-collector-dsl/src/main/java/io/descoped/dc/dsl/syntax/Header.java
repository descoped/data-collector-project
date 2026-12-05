package io.descoped.dc.dsl.syntax;

/**
 * A line at the top of a specification, before its functions.
 */
public sealed interface Header extends Statement permits Topic, Limit, Certificate, HeaderLine, Var, Identity, Auth {
}
