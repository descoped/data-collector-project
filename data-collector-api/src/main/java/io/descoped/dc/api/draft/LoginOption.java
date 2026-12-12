package io.descoped.dc.api.draft;

import java.util.List;
import java.util.Objects;

/**
 * A login a document declares, by the name it gives it. A draft writes the logins dc runs as they are, names the
 * credentials it needs, never their values, and says of the others in a comment what a person writes instead.
 */
public sealed interface LoginOption permits LoginOption.ClientCredentials, LoginOption.PersonLogin,
        LoginOption.ApiKey, LoginOption.HttpAuth, LoginOption.MutualTls {

    /**
     * The name the document gives the login.
     *
     * @return the name
     */
    String name();

    /**
     * OAuth 2.0's client credentials grant: a machine's login.
     *
     * @param name     the name
     * @param issuer   the issuer, whose metadata names its token endpoint, or {@code null} when the document gives
     *                 only a token URL
     * @param tokenUrl the token endpoint the document gives, or {@code null}
     * @param scopes   the scopes the document names
     */
    record ClientCredentials(String name, String issuer, String tokenUrl, List<String> scopes)
            implements LoginOption {

        /**
         * Creates the login; the list is copied.
         *
         * @param name     the name
         * @param issuer   the issuer, or {@code null}
         * @param tokenUrl the token endpoint, or {@code null}
         * @param scopes   the scopes
         * @throws NullPointerException     if the name or the scopes are {@code null}
         * @throws IllegalArgumentException if a text is not as {@link ApiOutline} requires
         */
        public ClientCredentials {
            DraftTexts.word(name, "name");
            DraftTexts.optionalPath(issuer, "issuer");
            DraftTexts.optionalPath(tokenUrl, "tokenUrl");
            scopes = DraftTexts.list(scopes, "scopes");
            scopes.forEach(scope -> DraftTexts.path(scope, "scopes"));
        }
    }

    /**
     * A login where a person signs in: OAuth 2.0's authorization code, implicit or password grant.
     *
     * @param name  the name
     * @param grant the grant: {@code authorization code}, {@code implicit} or {@code password}
     */
    record PersonLogin(String name, String grant) implements LoginOption {

        /**
         * Creates the login.
         *
         * @param name  the name
         * @param grant the grant
         * @throws NullPointerException     if a field is {@code null}
         * @throws IllegalArgumentException if a text is not a word of the outline
         */
        public PersonLogin {
            DraftTexts.word(name, "name");
            DraftTexts.word(grant, "grant");
        }
    }

    /**
     * A key the client sends in a header, a query parameter or a cookie.
     *
     * @param name    the name
     * @param in      where it goes: {@code header}, {@code query} or {@code cookie}
     * @param keyName the name of the header, the parameter or the cookie
     */
    record ApiKey(String name, String in, String keyName) implements LoginOption {

        /**
         * Creates the login.
         *
         * @param name    the name
         * @param in      where it goes
         * @param keyName the name it goes by
         * @throws NullPointerException     if a field is {@code null}
         * @throws IllegalArgumentException if a text is not a word of the outline
         */
        public ApiKey {
            DraftTexts.word(name, "name");
            DraftTexts.word(in, "in");
            DraftTexts.word(keyName, "keyName");
        }
    }

    /**
     * HTTP authentication with the {@code Authorization} header.
     *
     * @param name   the name
     * @param scheme the scheme, in lower case: {@code basic} or {@code bearer}
     */
    record HttpAuth(String name, String scheme) implements LoginOption {

        /**
         * Creates the login.
         *
         * @param name   the name
         * @param scheme the scheme
         * @throws NullPointerException     if a field is {@code null}
         * @throws IllegalArgumentException if a text is not a word of the outline
         */
        public HttpAuth {
            DraftTexts.word(name, "name");
            DraftTexts.word(scheme, "scheme");
        }
    }

    /**
     * A client certificate the client proves itself with in TLS.
     *
     * @param name the name
     */
    record MutualTls(String name) implements LoginOption {

        /**
         * Creates the login.
         *
         * @param name the name
         * @throws NullPointerException     if the name is {@code null}
         * @throws IllegalArgumentException if the name is not a word of the outline
         */
        public MutualTls {
            Objects.requireNonNull(name, "name");
            DraftTexts.word(name, "name");
        }
    }
}
