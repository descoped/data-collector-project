package io.descoped.dc.dsl.syntax;

/**
 * A function of a specification: a request, a feed or a crawl.
 */
public sealed interface Function extends Statement permits Request, Feed, Crawl, Journey {
}
