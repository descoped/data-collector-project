package io.descoped.dc.api.node;

import io.descoped.dc.api.security.Masking;

/**
 * A producer of a request body made from a JWT signed by an identity.
 *
 * @param identity the identity that signs the JWT
 * @param bindTo   the name of the variable the signed JWT is bound to when {@code token} is evaluated
 * @param token    the template that gives the body
 */
public record JwtTokenBodyPublisherProducer(Identity identity, String bindTo, Template token)
        implements IdentityTokenBodyPublisherProducer {

    /**
     * The identity's id and the variable, without the token text.
     *
     * @return the text for a log or a message
     */
    @Override
    public String toString() {
        return "JwtTokenBodyPublisherProducer[identity=" + (identity == null ? null : identity.id())
                + ", bindTo=" + bindTo + ", token=" + Masking.MASK + "]";
    }
}
