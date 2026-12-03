package io.descoped.dc.api.node.builder;

import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

/**
 * The claims of a JWT identity. Values may be expressions, which the engine evaluates when it creates the token. A
 * value: each setter gives a new instance.
 *
 * @param claims all claims, including issuer, audience and time to live, in the order they were set
 */
public record JwtClaims(@JsonProperty Map<String, String> claims) {

    private static final String ISSUER = "issuer";
    private static final String AUDIENCE = "audience";
    private static final String TIME_TO_LIVE_IN_SECONDS = "timeToLiveInSeconds";

    /**
     * Creates the claims, with an unmodifiable copy of the map, in its order.
     *
     * @param claims the claims by name
     */
    public JwtClaims {
        claims = Collections.unmodifiableMap(new LinkedHashMap<>(Objects.requireNonNull(claims, "claims")));
    }

    /**
     * Creates claims without any claim.
     */
    public JwtClaims() {
        this(Map.of());
    }

    /**
     * Sets the {@code issuer} claim.
     *
     * @param issuer the issuer
     * @return the claims with the issuer
     */
    public JwtClaims issuer(String issuer) {
        return claim(ISSUER, issuer);
    }

    /**
     * Sets the {@code audience} claim.
     *
     * @param audience the audience
     * @return the claims with the audience
     */
    public JwtClaims audience(String audience) {
        return claim(AUDIENCE, audience);
    }

    /**
     * Sets the token's time to live, which gives its expiry time.
     *
     * @param timeToLiveInSeconds the time to live in seconds
     * @return the claims with the time to live
     */
    public JwtClaims timeToLiveInSeconds(String timeToLiveInSeconds) {
        return claim(TIME_TO_LIVE_IN_SECONDS, timeToLiveInSeconds);
    }

    /**
     * Sets a claim.
     *
     * @param key   the claim's name
     * @param value the claim's value
     * @return the claims with the claim
     */
    public JwtClaims claim(String key, String value) {
        Map<String, String> copy = new LinkedHashMap<>(claims);
        copy.put(key, value);
        return new JwtClaims(copy);
    }

    /**
     * The {@code issuer} claim.
     *
     * @return the issuer, or {@code null} if not set
     */
    public String issuer() {
        return claims.get(ISSUER);
    }

    /**
     * The {@code audience} claim.
     *
     * @return the audience, or {@code null} if not set
     */
    public String audience() {
        return claims.get(AUDIENCE);
    }

    /**
     * The token's time to live.
     *
     * @return the time to live in seconds, or {@code null} if not set
     */
    public String timeToLiveInSeconds() {
        return claims.get(TIME_TO_LIVE_IN_SECONDS);
    }
}
