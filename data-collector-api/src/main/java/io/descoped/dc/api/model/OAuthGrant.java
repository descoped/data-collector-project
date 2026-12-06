package io.descoped.dc.api.model;

/**
 * The grant of an {@link OAuthLogin}: how it gets its access token from the issuer's token endpoint.
 */
public enum OAuthGrant {

    /**
     * The JWT bearer grant of RFC 7523: dc signs a JWT with the client's key, and the signed JWT is the grant.
     */
    JWT_BEARER("jwt bearer");

    private final String written;

    OAuthGrant(String written) {
        this.written = written;
    }

    /**
     * The grant as a text writes it after {@code grant}.
     *
     * @return the words
     */
    public String written() {
        return written;
    }
}
