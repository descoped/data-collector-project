package io.descoped.dc.api.node;

/**
 * A node of the specification's flow: a function or one of its steps. The nodes a flow node leads to are in its own
 * properties; {@link NodeWalker} visits them through the specification's functions.
 */
public sealed interface Node extends Base
        permits NodeWithId, Execute, Sequence, NextPage, Parallel, ForEach, Process, Console, AddContent, Publish {

}
