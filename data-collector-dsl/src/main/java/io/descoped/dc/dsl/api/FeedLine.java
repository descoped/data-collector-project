package io.descoped.dc.dsl.api;

import io.descoped.dc.dsl.syntax.Statement;


/**
 * A line of a feed about its paging value: where it starts, where the next page starts, what stops it, and what a
 * pass carries to the next.
 */
public sealed interface FeedLine extends Statement permits Start, Next, Stop, Carry {
}
