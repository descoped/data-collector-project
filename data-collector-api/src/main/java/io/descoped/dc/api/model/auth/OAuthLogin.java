package io.descoped.dc.api.model.auth;

import io.descoped.dc.api.model.Login;
import io.descoped.dc.api.model.Value;
import io.descoped.dc.api.model.core.ModelCollections;

import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * A standard OAuth 2.0 login: dc reads the issuer's metadata (RFC 8414, else OpenID Connect discovery), checks that
 * its {@code issuer} is this one exactly, gets an access token from its token endpoint with the grant, and gives every
 * request that names the login the header {@code Authorization} with the token: {@code Bearer}, or {@code DPoP} with a
 * new proof for each request when the token is bound with DPoP. What the standards decide is dc's, and no field
 * changes it: the claims {@code iss}, {@code iat}, {@code exp} and {@code jti} of what dc signs, the algorithm, the
 * lifetime of a grant, and the DPoP key; {@code aud} is the issuer, or the token endpoint when the text says so
 * ({@link Audience}).
 *
 * @param id           the login's id
 * @param issuer       the issuer identifier of the authorization server
 * @param clientId     the client id; not secret
 * @param client       how the client proves itself: a credential by its name, never a secret
 * @param grant        the grant
 * @param refreshToken the name of the secret that holds the refresh token, for {@link OAuthGrant#REFRESH_TOKEN} and
 *                     no other grant; else {@code null}
 * @param journey      the id of the journey in whose browser a person logs in, for
 *                     {@link OAuthGrant#AUTHORIZATION_CODE} and no other grant; else {@code null}
 * @param redirect     the client's registered redirect URI, which dc catches in the journey's browser and never serves,
 *                     for {@link OAuthGrant#AUTHORIZATION_CODE} and no other grant; else {@code null}
 * @param scope        the scope asked for, or {@code null} for none
 * @param level        the authentication context class the login asks for ({@code acr_values}) and requires in the
 *                     ID token ({@code acr}), for {@link OAuthGrant#AUTHORIZATION_CODE} alone; or {@code null}
 * @param resources    the resource indicators (RFC 8707), in the order written
 * @param claims       the further claims of a JWT bearer grant, the value by name, in the order written
 * @param audience     the audience of what the login signs: its client assertion and its JWT bearer grant
 * @param binding      how the token is bound to dc, or {@code null} when it is not
 * @param profile      the profile the login must meet, or {@code null} for none
 * @param origins      the origins beside the source's that its session may go to, in the order written
 */
public record OAuthLogin(String id, Value issuer, Value clientId, ClientProof client, OAuthGrant grant,
                         String refreshToken, String journey, Value redirect, Value scope, Value level,
                         List<Value> resources, Map<String, Value> claims, Audience audience, TokenBinding binding,
                         OAuthProfile profile, List<Value> origins)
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
     * @param journey      the id of the journey, for the authorization code grant only, or {@code null}
     * @param redirect     the redirect URI, for the authorization code grant only, or {@code null}
     * @param scope        the scope, or {@code null}
     * @param level        the authentication context class, for the authorization code grant only, or {@code null}
     * @param resources    the resource indicators
     * @param claims       the further claims
     * @param audience     the audience of what the login signs
     * @param binding      how the token is bound, or {@code null}
     * @param profile      the profile, or {@code null}
     * @param origins      the further origins of its session
     * @throws NullPointerException     if a part that is not optional (the audience among them) is {@code null}, or a
     *                                  list or the claims hold
     *                                  {@code null}
     * @throws IllegalArgumentException if the id, the name of a claim or the name of the refresh token is blank, or a
     *                                  refresh token is named for another grant than the refresh token grant, or none
     *                                  for it, or a journey and a redirect URI are given for another grant than the
     *                                  authorization code grant, or not both for it, or a level for another grant
     */
    public OAuthLogin {
        ModelCollections.name(id, "id");
        Objects.requireNonNull(issuer, "issuer");
        Objects.requireNonNull(clientId, "clientId");
        Objects.requireNonNull(client, "client");
        Objects.requireNonNull(grant, "grant");
        Objects.requireNonNull(audience, "audience");
        ModelCollections.optionalName(refreshToken, "refreshToken");
        if ((grant == OAuthGrant.REFRESH_TOKEN) != (refreshToken != null)) {
            throw new IllegalArgumentException("A refresh token is named for the refresh token grant, and for no"
                    + " other");
        }
        ModelCollections.optionalName(journey, "journey");
        boolean code = grant == OAuthGrant.AUTHORIZATION_CODE;
        if (code != (journey != null) || code != (redirect != null)) {
            throw new IllegalArgumentException("A journey and a redirect URI are given for the authorization code"
                    + " grant, and for no other");
        }
        if (level != null && !code) {
            throw new IllegalArgumentException("A level is given for the authorization code grant alone");
        }
        resources = ModelCollections.list(resources, "resources");
        claims = ModelCollections.map(claims, "claims");
        origins = ModelCollections.list(origins, "origins");
    }

    /**
     * The id, the grant, its journey, whether it asks for a level, the audience, the binding, the profile, the names of
     * the claims and how many resources and origins it lists, without the issuer, the client, the redirect URI, the
     * scope, the level or a claim's value: each may read a parameter or hold a secret.
     *
     * @return the text for a log or a message
     */
    @Override
    public String toString() {
        return "OAuthLogin[id=" + id + ", client=" + client.kind().written() + ", grant=" + grant.written()
                + (journey == null ? "" : ", journey=" + journey) + (level == null ? "" : ", level")
                + ", resources=" + resources.size() + ", claims=" + claims.keySet()
                + ", audience=" + audience.written()
                + ", binding=" + (binding == null ? "none" : binding.written())
                + ", profile=" + (profile == null ? "none" : profile.written()) + ", origins=" + origins.size() + "]";
    }
}
