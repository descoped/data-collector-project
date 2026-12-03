package io.descoped.dc.api.node;

/**
 * A producer of a request body made from an identity's token.
 */
public sealed interface IdentityTokenBodyPublisherProducer extends BodyPublisherProducer
        permits JwtTokenBodyPublisherProducer {
}
