package io.descoped.dc.api.plan;

import java.util.List;

/**
 * The codes of the diagnostics about the logins of the feature {@code auth}: those {@link ModelChecks} gives about a
 * model ({@link #CYCLE}, {@link #RESERVED_CLAIM}, {@link #CLAIM_NOT_HERE}, {@link #NOT_AN_ISSUER}, and
 * {@link #CLIENT_PROOF} for a proof the grant cannot use), and those the reading of a text gives, where the model
 * cannot hold what the text says ({@link #MISSING_LINE}, {@link #CLIENT_PROOF} for none or two,
 * {@link #DUPLICATE_CLAIM}).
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
     * Logins that use each other in a ring, a login that uses itself among them.
     */
    public static final String CYCLE = "auth.cycle";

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
            CLAIM_NOT_HERE, NOT_AN_ISSUER, CYCLE);

    private AuthCodes() {
    }
}
