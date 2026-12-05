package io.descoped.dc.dsl.syntax;

/**
 * A line of a feed about its paging value: where it starts, where the next page starts, and what stops it.
 */
public sealed interface FeedLine extends Statement permits Start, Next, Stop {
}
