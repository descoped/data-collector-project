package io.descoped.dc.api.node;

/**
 * A configuration section of a specification: its {@link FlowContext} or its {@link Security}.
 */
public sealed interface Configuration extends Leaf permits FlowContext, Security {
}
