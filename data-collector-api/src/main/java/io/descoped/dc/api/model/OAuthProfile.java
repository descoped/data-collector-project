package io.descoped.dc.api.model;

/**
 * A profile an {@link OAuthLogin} must meet, the words after {@code profile}: dc checks it before the run, from the
 * text, at the start of the run, from the issuer's metadata and the client's key, and on every answer.
 */
public enum OAuthProfile {

    /**
     * {@code profile fapi 2}: the FAPI 2.0 Security Profile (Final, February 2025), as a client of a machine API meets
     * it: the grant client credentials or refresh token, the client proving itself with a key, a certificate or mutual
     * TLS, never a shared secret, sender-constrained tokens ({@code bind dpop} or {@code bind tls}), and only
     * {@code PS256}, {@code ES256} or {@code EdDSA}.
     */
    FAPI_2("fapi 2");

    private final String written;

    OAuthProfile(String written) {
        this.written = written;
    }

    /**
     * The words after {@code profile}.
     *
     * @return the words
     */
    public String written() {
        return written;
    }
}
