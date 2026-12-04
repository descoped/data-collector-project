package io.descoped.dc.api.model;

import java.util.Map;
import java.util.Objects;

/**
 * An identity that signs a JWT grant with the key of a certificate bundle. A {@link Sign} of a request body names it
 * by its id.
 *
 * @param id         the identity's id
 * @param bundle     the name of the certificate bundle whose key signs
 * @param issuer     the issuer of the grant
 * @param audience   the audience of the grant
 * @param scope      the scope the grant asks for
 * @param timeToLive the time to live of the grant, in seconds
 * @param claims     the other claims of the grant, the value by name, in the order written
 */
public record JwtIdentity(String id, String bundle, Value issuer, Value audience, Value scope, Value timeToLive,
                          Map<String, Value> claims) {

    /**
     * Creates the identity, with an unmodifiable copy of its claims, in the order given.
     *
     * @param id         the identity's id
     * @param bundle     the name of the certificate bundle
     * @param issuer     the issuer
     * @param audience   the audience
     * @param scope      the scope
     * @param timeToLive the time to live, in seconds
     * @param claims     the other claims
     * @throws NullPointerException     if a part is {@code null}, or the claims hold {@code null}
     * @throws IllegalArgumentException if the id, the bundle or the name of a claim is blank
     */
    public JwtIdentity {
        ModelCollections.name(id, "id");
        ModelCollections.name(bundle, "bundle");
        Objects.requireNonNull(issuer, "issuer");
        Objects.requireNonNull(audience, "audience");
        Objects.requireNonNull(scope, "scope");
        Objects.requireNonNull(timeToLive, "timeToLive");
        claims = ModelCollections.map(claims, "claims");
    }

    /**
     * The id alone: the fields and the claims of an identity may hold a secret.
     *
     * @return the text for a log or a message
     */
    @Override
    public String toString() {
        return "JwtIdentity[id=" + id + "]";
    }
}
