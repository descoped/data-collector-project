package io.descoped.dc.api.model;

/**
 * The grant of an {@link OAuthLogin}: how it gets its access token from the issuer's token endpoint.
 */
public enum OAuthGrant {

    /**
     * The JWT bearer grant of RFC 7523: dc signs a JWT with the client's key, and the signed JWT is the grant.
     */
    JWT_BEARER("jwt bearer"),

    /**
     * The client credentials grant of RFC 6749 4.4: the client proves itself with its {@link ClientProof}, a signed
     * assertion ({@code private_key_jwt}) for a certificate or a key, HTTP Basic for a secret, mutual TLS for a bundle.
     */
    CLIENT_CREDENTIALS("client credentials");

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
