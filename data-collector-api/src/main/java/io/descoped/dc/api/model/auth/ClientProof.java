package io.descoped.dc.api.model.auth;

import io.descoped.dc.api.model.core.ModelCollections;

import java.util.Objects;

/**
 * How the client of an {@link OAuthLogin} proves itself to the issuer: a credential named, never written. The name is
 * that of a certificate bundle or of a secret in the worker's secrets provider; the operator binds each credential to
 * the issuers it may go to.
 *
 * @param kind the kind of proof
 * @param name the name of the certificate bundle or of the secret
 */
public record ClientProof(Kind kind, String name) {

    /**
     * Creates the proof.
     *
     * @param kind the kind
     * @param name the name
     * @throws NullPointerException     if a part is {@code null}
     * @throws IllegalArgumentException if the name is blank
     */
    public ClientProof {
        Objects.requireNonNull(kind, "kind");
        ModelCollections.name(name, "name");
    }

    /**
     * Whether the proof signs: a certificate or a key, which a JWT bearer grant and a client assertion are signed
     * with.
     *
     * @return {@code true} for {@link Kind#CERTIFICATE} and {@link Kind#KEY}
     */
    public boolean signs() {
        return kind == Kind.CERTIFICATE || kind == Kind.KEY;
    }

    /**
     * The kind of proof, the word after {@code client}.
     */
    public enum Kind {
        /**
         * {@code client certificate "bundle"}: the key of the certificate bundle signs, and the bundle's certificates
         * go in the header of what it signs ({@code x5c}).
         */
        CERTIFICATE("certificate"),
        /**
         * {@code client key "name"}: a private key in the secrets provider, a JWK or PKCS#8, signs, and its key id
         * goes in the header of what it signs ({@code kid}).
         */
        KEY("key"),
        /**
         * {@code client secret "name"}: a shared secret in the secrets provider, sent as HTTP Basic to the token
         * endpoint only ({@code client_secret_basic}).
         */
        SECRET("secret"),
        /**
         * {@code client tls "bundle"}: mutual TLS with the certificate bundle at the issuer's endpoints
         * ({@code tls_client_auth}, RFC 8705).
         */
        TLS("tls");

        private final String written;

        Kind(String written) {
            this.written = written;
        }

        /**
         * The word after {@code client}.
         *
         * @return the word
         */
        public String written() {
            return written;
        }
    }
}
