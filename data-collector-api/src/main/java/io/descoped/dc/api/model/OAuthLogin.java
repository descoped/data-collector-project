package io.descoped.dc.api.model;

import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * A standard OAuth 2.0 login: dc reads the issuer's metadata (RFC 8414, else OpenID Connect discovery), checks that
 * its {@code issuer} is this one exactly, gets an access token from its token endpoint with the grant, and gives every
 * request that names the login the header {@code Authorization} with the token: {@code Bearer}, or {@code DPoP} with a
 * new proof for each request when the token is bound with DPoP. What the standards decide is dc's, and no field
 * changes it: the claims {@code iss}, {@code aud}, {@code iat}, {@code exp} and {@code jti} of what dc signs, the
 * algorithm, the lifetime of a grant, and the DPoP key.
 *
 * @param id           the login's id
 * @param issuer       the issuer identifier of the authorization server
 * @param clientId     the client id; not secret
 * @param client       how the client proves itself: a credential by its name, never a secret
 * @param grant        the grant
 * @param refreshToken the name of the secret that holds the refresh token, for {@link OAuthGrant#REFRESH_TOKEN} and
 *                     no other grant; else {@code null}
 * @param scope        the scope asked for, or {@code null} for none
 * @param resources    the resource indicators (RFC 8707), in the order written
 * @param claims       the further claims of a JWT bearer grant, the value by name, in the order written
 * @param binding      how the token is bound to dc, or {@code null} when it is not
 * @param profile      the profile the login must meet, or {@code null} for none
 * @param origins      the origins beside the source's that its session may go to, in the order written
 */
public record OAuthLogin(String id, Value issuer, Value clientId, ClientProof client, OAuthGrant grant,
                         String refreshToken, Value scope, List<Value> resources, Map<String, Value> claims,
                         TokenBinding binding, OAuthProfile profile, List<Value> origins)
        implements Login {

    /**
     * Creates the login, with unmodifiable copies of its lists and claims, in the order given.
     *
     * @param id           the login's id
     * @param issuer       the issuer
     * @param clientId     the client id
     * @param client       how the client proves itself
     * @param grant        the grant
     * @param refreshToken the name of the refresh token's secret, for the refresh token grant only, or {@code null}
     * @param scope        the scope, or {@code null}
     * @param resources    the resource indicators
     * @param claims       the further claims
     * @param binding      how the token is bound, or {@code null}
     * @param profile      the profile, or {@code null}
     * @param origins      the further origins of its session
     * @throws NullPointerException     if a part that is not optional is {@code null}, or a list or the claims hold
     *                                  {@code null}
     * @throws IllegalArgumentException if the id, the name of a claim or the name of the refresh token is blank, or a
     *                                  refresh token is named for another grant than the refresh token grant, or none
     *                                  for it
     */
    public OAuthLogin {
        ModelCollections.name(id, "id");
        Objects.requireNonNull(issuer, "issuer");
        Objects.requireNonNull(clientId, "clientId");
        Objects.requireNonNull(client, "client");
        Objects.requireNonNull(grant, "grant");
        ModelCollections.optionalName(refreshToken, "refreshToken");
        if ((grant == OAuthGrant.REFRESH_TOKEN) != (refreshToken != null)) {
            throw new IllegalArgumentException("A refresh token is named for the refresh token grant, and for no"
                    + " other");
        }
        resources = ModelCollections.list(resources, "resources");
        claims = ModelCollections.map(claims, "claims");
        origins = ModelCollections.list(origins, "origins");
    }

    /**
     * The id, the grant, the binding, the profile, the names of the claims and how many resources and origins it
     * lists, without the issuer, the client, the scope or a claim's value: each may hold a secret.
     *
     * @return the text for a log or a message
     */
    @Override
    public String toString() {
        return "OAuthLogin[id=" + id + ", client=" + client.kind().written() + ", grant=" + grant.written()
                + ", resources=" + resources.size() + ", claims=" + claims.keySet()
                + ", binding=" + (binding == null ? "none" : binding.written())
                + ", profile=" + (profile == null ? "none" : profile.written()) + ", origins=" + origins.size() + "]";
    }
}
