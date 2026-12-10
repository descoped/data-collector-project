package io.descoped.dc.dsl.api;

import io.descoped.dc.dsl.syntax.Statement;


/**
 * A step: what is done with an answer, or with an item.
 */
public sealed interface Step extends Statement permits Call, Items, Each, Store, Process {
}
