package io.descoped.dc.dsl.api;

import io.descoped.dc.dsl.syntax.Statement;


/**
 * A line of a <code>limits</code> block: a cap, the start, a signal of the host, a budget or a cost.
 */
public sealed interface LimitLine extends Statement permits AtMost, StartWith, BusyStatus, BlockedStatus, BlockedBody,
        Budget, Cost {
}
