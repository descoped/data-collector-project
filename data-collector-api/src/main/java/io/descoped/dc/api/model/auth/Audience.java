package io.descoped.dc.api.model.auth;

/**
 * The audience ({@code aud}) of what an {@link OAuthLogin} signs, its client assertion ({@code private_key_jwt}) and
 * its JWT bearer grant: the issuer, as RFC 7523bis and FAPI 2.0 have it, unless the text says
 * {@code audience token endpoint}.
 */
public enum Audience {

    /**
     * The issuer identifier, the default, which the text does not write: {@code aud} the issuer, and a client
     * assertion of {@code typ} {@code client-authentication+jwt} (RFC 7523bis).
     */
    ISSUER("issuer"),

    /**
     * {@code audience token endpoint}: {@code aud} the {@code token_endpoint} of the issuer's metadata, as RFC 7523
     * section 3 has it, for an issuer that reads that audience alone, and a client assertion of {@code typ}
     * {@code JWT}. Never under {@code profile fapi 2}.
     */
    TOKEN_ENDPOINT("token endpoint");

    private final String written;

    Audience(String written) {
        this.written = written;
    }

    /**
     * The words after {@code audience}; the issuer's is never written, as it is the default.
     *
     * @return the words
     */
    public String written() {
        return written;
    }
}
