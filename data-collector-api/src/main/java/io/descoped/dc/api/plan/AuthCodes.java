package io.descoped.dc.api.plan;

import java.util.List;

/**
 * The codes of the diagnostics about the logins of the feature {@code auth}: those {@link ModelChecks} gives about a
 * model ({@link #CYCLE}, {@link #NOT_A_JOURNEY}, {@link #RESERVED_CLAIM}, {@link #CLAIM_NOT_HERE}, {@link
 * #NOT_AN_ISSUER}, {@link #TLS_BUNDLE}, {@link #NOT_A_REDIRECT}, {@link #REDIRECT_QUERY}, {@link #JOURNEY_TAKEN},
 * the checks of the profile {@code fapi 2} ({@link #FAPI_GRANT}, {@link #FAPI_CLIENT_PROOF}, {@link #FAPI_UNBOUND}),
 * and {@link #CLIENT_PROOF} for a proof the grant cannot use), and those the reading of a text gives, where the model
 * cannot hold what the text says ({@link #MISSING_LINE}, {@link #CLIENT_PROOF} for none or two,
 * {@link #DUPLICATE_CLAIM}, {@link #NOT_FOR_GRANT}).
 */
public final class AuthCodes {

    /**
     * An {@code oauth} login without its {@code client id} line, or with two.
     */
    public static final String MISSING_LINE = "auth.missing-line";

    /**
     * An {@code oauth} login with no proof of the client, with two, or with one its grant cannot use: a JWT bearer
     * grant is signed with a {@code client certificate} or a {@code client key}.
     */
    public static final String CLIENT_PROOF = "auth.client-proof";

    /**
     * Two {@code claim} lines of one login with the same name.
     */
    public static final String DUPLICATE_CLAIM = "auth.duplicate-claim";

    /**
     * A {@code claim} that dc sets itself ({@code iss}, {@code aud}, {@code iat}, {@code exp}, {@code jti}), or
     * {@code scope} or {@code resource}, which have lines of their own.
     */
    public static final String RESERVED_CLAIM = "auth.reserved-claim";

    /**
     * A {@code claim} line in a login whose grant is not the JWT bearer grant, which alone has claims of the text's.
     */
    public static final String CLAIM_NOT_HERE = "auth.claim-not-here";

    /**
     * An issuer, written in full, that is not an issuer identifier: an {@code https} URL with a host and no query or
     * fragment.
     */
    public static final String NOT_AN_ISSUER = "auth.not-an-issuer";

    /**
     * {@code bind tls} without {@code client tls}, or with a source whose {@code certificate} does not name the bundle
     * of the login's {@code client tls}: the resource server would not see the certificate the token is bound to.
     */
    public static final String TLS_BUNDLE = "auth.tls-bundle";

    /**
     * A login under {@code profile fapi 2} whose grant FAPI 2.0 does not allow: client credentials, refresh token and
     * authorization code alone.
     */
    public static final String FAPI_GRANT = "auth.fapi-grant";

    /**
     * A login under {@code profile fapi 2} whose client proves itself with a shared secret: FAPI 2.0 takes a key, a
     * certificate or mutual TLS.
     */
    public static final String FAPI_CLIENT_PROOF = "auth.fapi-client-proof";

    /**
     * A login under {@code profile fapi 2} whose token is not bound: FAPI 2.0 needs {@code bind dpop} or
     * {@code bind tls}.
     */
    public static final String FAPI_UNBOUND = "auth.fapi-unbound";

    /**
     * {@code audience token endpoint} in a login under {@code profile fapi 2}: FAPI 2.0 takes the issuer as the
     * audience of what a client signs, and nothing else.
     */
    public static final String AUDIENCE_FAPI = "auth.audience-fapi";

    /**
     * {@code audience token endpoint} in a login that signs nothing: its client proves itself with a shared secret or
     * mutual TLS, so there is no audience to set.
     */
    public static final String AUDIENCE_UNSIGNED = "auth.audience-unsigned";

    /**
     * Logins that use each other in a ring, a login that uses itself among them.
     */
    public static final String CYCLE = "auth.cycle";

    /**
     * A login from or through a name that is not a journey in a browser of the specification: <code>auth bank from
     * login</code> names the journey whose session it is, <code>grant authorization code through login</code> the
     * journey in whose browser a person logs in; a journey by requests has no browser.
     */
    public static final String NOT_A_JOURNEY = "auth.not-a-journey";

    /**
     * A {@code redirect} or {@code level} line in a login whose grant is not the authorization code grant, which alone
     * takes them, or a login of the authorization code grant without its {@code redirect}.
     */
    public static final String NOT_FOR_GRANT = "auth.not-for-grant";

    /**
     * A redirect URI, written in full, that is not one dc can catch: {@code https://}, or {@code http://} to a loopback
     * host (RFC 8252 7.3), with a host and no fragment.
     */
    public static final String NOT_A_REDIRECT = "auth.not-a-redirect";

    /**
     * A redirect URI, written in full, whose query names a parameter of the issuer's answer ({@code state},
     * {@code code}, {@code iss} or {@code error}): the answer adds them to the redirect URI, and dc could not tell the
     * client's own from the answer's.
     */
    public static final String REDIRECT_QUERY = "auth.redirect-query";

    /**
     * A journey that a login of the authorization code grant goes through, and that another login goes through or is
     * from: the journey's browser ends at the issuer's redirect, and gives one login its session.
     */
    public static final String JOURNEY_TAKEN = "auth.journey-taken";

    /**
     * The claims dc sets itself in what it signs, which no {@code claim} line may name; {@code scope} and
     * {@code resource} have lines of their own.
     */
    public static final List<String> RESERVED_CLAIMS = List.of("iss", "aud", "iat", "exp", "jti", "scope",
            "resource");

    /**
     * Every code, in the order above.
     */
    public static final List<String> ALL = List.of(MISSING_LINE, CLIENT_PROOF, DUPLICATE_CLAIM, RESERVED_CLAIM,
            CLAIM_NOT_HERE, NOT_AN_ISSUER, TLS_BUNDLE, FAPI_GRANT, FAPI_CLIENT_PROOF, FAPI_UNBOUND, AUDIENCE_FAPI,
            AUDIENCE_UNSIGNED, CYCLE, NOT_A_JOURNEY, NOT_FOR_GRANT, NOT_A_REDIRECT, REDIRECT_QUERY, JOURNEY_TAKEN);

    private AuthCodes() {
    }
}
