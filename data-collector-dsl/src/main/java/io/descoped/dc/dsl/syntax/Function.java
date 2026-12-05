package io.descoped.dc.dsl.syntax;

/**
 * A function of a specification: a request or a feed.
 */
public sealed interface Function extends Statement permits Request, Feed {
}
