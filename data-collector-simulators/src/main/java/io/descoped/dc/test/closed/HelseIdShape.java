package io.descoped.dc.test.closed;

import io.descoped.dc.testkit.simulator.OAuthIssuer;

import java.util.List;

/**
 * The shape of HelseID (Norsk helsenett), given to an issuer of the test kit ({@link OAuthIssuer}): client
 * authentication by {@code private_key_jwt} alone, of {@code typ} {@code client-authentication+jwt}, signed with
 * PS256, ES256 or EdDSA; the client credentials, refresh token and authorization code grants; and a DPoP proof with
 * every token request, with the issuer's nonce.
 */
public final class HelseIdShape {

    private HelseIdShape() {
    }

    /**
     * Gives an issuer HelseID's shape. A change a test makes to the metadata afterwards is made to the metadata of this
     * shape.
     *
     * @param issuer the issuer
     * @return the issuer
     */
    public static OAuthIssuer apply(OAuthIssuer issuer) {
        issuer.algorithms(OAuthIssuer.FAPI_ALGORITHMS)
                .requireType("client-authentication+jwt")
                .requireDpop(true)
                .requireNonce(true);
        return issuer.metadata(served -> {
            served.put("grant_types_supported", List.of(OAuthIssuer.CLIENT_CREDENTIALS, OAuthIssuer.REFRESH_TOKEN,
                    OAuthIssuer.AUTHORIZATION_CODE));
            served.put("token_endpoint_auth_methods_supported", List.of("private_key_jwt"));
            return served;
        });
    }
}
