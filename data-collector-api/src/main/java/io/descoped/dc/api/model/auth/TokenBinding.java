package io.descoped.dc.api.model.auth;

/**
 * How the access token of an {@link OAuthLogin} is bound to dc, the word after {@code bind}: a token bound so is of no
 * use to whoever takes it from a log or on the way, without what dc holds.
 */
public enum TokenBinding {

    /**
     * {@code bind dpop}: DPoP (RFC 9449), a key dc makes in memory for the run, never exported or written, which signs
     * a new proof for every request and every attempt.
     */
    DPOP("dpop"),

    /**
     * {@code bind tls}: certificate-bound tokens (RFC 8705), bound to the certificate of the login's {@code client tls}
     * bundle, which the source's {@code certificate} offers at the resource server too.
     */
    TLS("tls");

    private final String written;

    TokenBinding(String written) {
        this.written = written;
    }

    /**
     * The word after {@code bind}.
     *
     * @return the word
     */
    public String written() {
        return written;
    }
}
