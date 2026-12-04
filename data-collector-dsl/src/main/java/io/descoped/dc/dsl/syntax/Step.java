package io.descoped.dc.dsl.syntax;

/**
 * A step: what is done with an answer, or with an item.
 */
public sealed interface Step extends Statement permits Call, Items, Each, Store, Next, Console, Process {
}
