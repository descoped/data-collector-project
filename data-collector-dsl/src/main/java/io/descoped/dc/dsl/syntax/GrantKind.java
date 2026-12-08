package io.descoped.dc.dsl.syntax;

/**
 * The grant of an <code>oauth</code> login, after <code>grant</code>.
 */
public enum GrantKind {
    /**
     * <code>jwt bearer</code>: the JWT bearer grant of RFC 7523.
     */
    JWT_BEARER("jwt bearer"),
    /**
     * <code>client credentials</code>: the client credentials grant of RFC 6749.
     */
    CLIENT_CREDENTIALS("client credentials"),
    /**
     * <code>refresh token "name"</code>: the refresh token grant of RFC 6749, the refresh token a secret by its name.
     */
    REFRESH_TOKEN("refresh token"),
    /**
     * <code>authorization code through journey</code>: the authorization code grant of RFC 6749, with PAR and PKCE, a
     * person logging in in the browser of the journey.
     */
    AUTHORIZATION_CODE("authorization code");

    private final String words;

    GrantKind(String words) {
        this.words = words;
    }

    /**
     * The words after <code>grant</code>, as written, without the name of a refresh token.
     *
     * @return the words
     */
    public String words() {
        return words;
    }
}
