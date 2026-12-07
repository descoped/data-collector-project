package io.descoped.dc.dsl.syntax;

/**
 * The proof of the client of an <code>oauth</code> login, the word after <code>client</code>.
 */
public enum ProofKind {
    /**
     * <code>certificate</code>: the key of a certificate bundle signs, and its certificates go with what it signs.
     */
    CERTIFICATE("certificate"),
    /**
     * <code>key</code>: a private key of the secrets provider signs, and its key id goes with what it signs.
     */
    KEY("key"),
    /**
     * <code>secret</code>: a shared secret of the secrets provider, sent as HTTP Basic.
     */
    SECRET("secret"),
    /**
     * <code>tls</code>: mutual TLS with a certificate bundle.
     */
    TLS("tls");

    private final String word;

    ProofKind(String word) {
        this.word = word;
    }

    /**
     * The word after <code>client</code>.
     *
     * @return the word
     */
    public String word() {
        return word;
    }
}
