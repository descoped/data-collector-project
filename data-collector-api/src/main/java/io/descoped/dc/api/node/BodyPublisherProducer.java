package io.descoped.dc.api.node;

/**
 * A node that produces the data of a request body.
 */
public sealed interface BodyPublisherProducer extends Leaf
        permits StringBodyPublisherProducer, IdentityTokenBodyPublisherProducer {

}
