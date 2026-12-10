package io.descoped.dc.dsl.api;

import io.descoped.dc.dsl.syntax.Statement;

/**
 * A line of the block of a <code>budget</code>: what the source's answers say of the budget.
 */
public sealed interface BudgetLine extends Statement permits LeftFrom, RenewsFrom {
}
