package io.descoped.dc.dsl.syntax;

/**
 * A function of a specification: a request or a paginate.
 */
public sealed interface Function extends Statement permits Request, Paginate {
}
