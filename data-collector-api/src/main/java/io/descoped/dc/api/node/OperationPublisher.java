package io.descoped.dc.api.node;

/**
 * A node that publishes data of an operation's request.
 */
public sealed interface OperationPublisher extends Leaf permits BodyPublisher {
}
