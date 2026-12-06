package io.descoped.dc.api.model;

import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * A standard OAuth 2.0 login: dc reads the issuer's metadata (RFC 8414, else OpenID Connect discovery), checks that
 * its {@code issuer} is this one exactly, gets an access token from its token endpoint with the grant, and gives every
 * request that names the login the header {@code Authorization: Bearer} with the token. What the standards decide is
 * dc's, and no field changes it: the claims {@code iss}, {@code aud}, {@code iat}, {@code exp} and {@code jti} of what
 * dc signs, the algorithm, and the lifetime of a grant.
 *
 * @param id                the login's id
 * @param issuer            the issuer identifier of the authorization server
 * @param clientId          the client id; not secret
 * @param clientCertificate the name of the certificate bundle whose key signs for the client and whose certificates
 *                          the grant's header holds ({@code x5c}); the name only, never a secret
 * @param grant             the grant
 * @param scope             the scope asked for, or {@code null} for none
 * @param resources         the resource indicators (RFC 8707), in the order written
 * @param claims            the further claims of a JWT bearer grant, the value by name, in the order written
 * @param origins           the origins beside the source's that its session may go to, in the order written
 */
public record OAuthLogin(String id, Value issuer, Value clientId, String clientCertificate, OAuthGrant grant,
                         Value scope, List<Value> resources, Map<String, Value> claims, List<Value> origins)
        implements Login {

    /**
     * Creates the login, with unmodifiable copies of its lists and claims, in the order given.
     *
     * @param id                the login's id
     * @param issuer            the issuer
     * @param clientId          the client id
     * @param clientCertificate the name of the certificate bundle
     * @param grant             the grant
     * @param scope             the scope, or {@code null}
     * @param resources         the resource indicators
     * @param claims            the further claims
     * @param origins           the further origins of its session
     * @throws NullPointerException     if a part that is not optional is {@code null}, or a list or the claims hold
     *                                  {@code null}
     * @throws IllegalArgumentException if the id, the name of the bundle or the name of a claim is blank
     */
    public OAuthLogin {
        ModelCollections.name(id, "id");
        Objects.requireNonNull(issuer, "issuer");
        Objects.requireNonNull(clientId, "clientId");
        ModelCollections.name(clientCertificate, "clientCertificate");
        Objects.requireNonNull(grant, "grant");
        resources = ModelCollections.list(resources, "resources");
        claims = ModelCollections.map(claims, "claims");
        origins = ModelCollections.list(origins, "origins");
    }

    /**
     * The id, the grant, the names of the claims and how many resources and origins it lists, without the issuer,
     * the client, the scope or a claim's value: each may hold a secret.
     *
     * @return the text for a log or a message
     */
    @Override
    public String toString() {
        return "OAuthLogin[id=" + id + ", grant=" + grant.written() + ", resources=" + resources.size() + ", claims="
                + claims.keySet() + ", origins=" + origins.size() + "]";
    }
}
