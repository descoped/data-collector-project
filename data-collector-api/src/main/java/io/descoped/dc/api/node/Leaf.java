package io.descoped.dc.api.node;

/**
 * A node without children.
 */
public sealed interface Leaf extends Base
        permits Configuration, Identity, Validator, ResponsePredicate, OperationPublisher, BodyPublisherProducer {

}
