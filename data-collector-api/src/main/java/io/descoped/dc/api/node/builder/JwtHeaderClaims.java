package io.descoped.dc.api.node.builder;

import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

/**
 * The header settings of a JWT identity: the signing algorithm and the SSL bundle whose key signs the token and
 * whose certificate chain goes in the {@code x5c} header. A value: each setter gives a new instance.
 *
 * @param headerClaims the settings by name, in the order they were set
 */
public record JwtHeaderClaims(@JsonProperty Map<String, String> headerClaims) {

    private static final String ALG = "alg";
    private static final String SSL_BUNDLE_NAME = "sslBundleName";

    /**
     * Creates the settings, with an unmodifiable copy of the map, in its order.
     *
     * @param headerClaims the settings by name
     */
    public JwtHeaderClaims {
        headerClaims = Collections.unmodifiableMap(new LinkedHashMap<>(Objects.requireNonNull(headerClaims, "headerClaims")));
    }

    /**
     * Creates empty settings.
     */
    public JwtHeaderClaims() {
        this(Map.of());
    }

    /**
     * Sets the {@code alg} header.
     *
     * @param alg the algorithm, for example {@code RS256}
     * @return the settings with the algorithm
     */
    public JwtHeaderClaims alg(String alg) {
        return with(ALG, alg);
    }

    /**
     * Sets the name of the SSL bundle that holds the key pair and certificate chain of the token.
     *
     * @param sslBundleName the SSL bundle's name
     * @return the settings with the SSL bundle
     */
    public JwtHeaderClaims x509CertChain(String sslBundleName) {
        return with(SSL_BUNDLE_NAME, sslBundleName);
    }

    /**
     * The {@code alg} header.
     *
     * @return the algorithm, or {@code null} if not set
     */
    public String alg() {
        return headerClaims.get(ALG);
    }

    /**
     * The name of the SSL bundle that holds the key pair and certificate chain of the token.
     *
     * @return the SSL bundle's name, or {@code null} if not set
     */
    public String sslBundleName() {
        return headerClaims.get(SSL_BUNDLE_NAME);
    }

    private JwtHeaderClaims with(String name, String value) {
        Map<String, String> settings = new LinkedHashMap<>(headerClaims);
        settings.put(name, value);
        return new JwtHeaderClaims(settings);
    }
}
