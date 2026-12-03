package io.descoped.dc.api.node;

/**
 * A node of the specification's flow: a function or one of its steps. The nodes a flow node leads to are in its own
 * properties; {@link NodeWalker} visits them through the specification's functions.
 */
public interface Node extends Base {

}
