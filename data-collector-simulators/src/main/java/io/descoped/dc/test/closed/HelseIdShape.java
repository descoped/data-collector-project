package io.descoped.dc.test.closed;

import io.descoped.dc.test.simulator.OAuthProvider;

import java.util.List;

/**
 * The shape of HelseID (Norsk helsenett), given to the scripted issuer of data-collector-testutils: client
 * authentication by {@code private_key_jwt} alone, of {@code typ} {@code client-authentication+jwt}, signed with
 * PS256, ES256 or EdDSA; the client credentials, refresh token and authorization code grants; and a DPoP proof with
 * every token request, with the issuer's nonce.
 */
public final class HelseIdShape {

    private HelseIdShape() {
    }

    /**
     * Makes an issuer of HelseID's shape, until it is reset. A change a test makes to the metadata afterwards is made
     * to the metadata of this shape.
     *
     * @param provider the issuer, such as {@code Simulator.oauth()}
     */
    public static void apply(OAuthProvider provider) {
        provider.algorithms(OAuthProvider.FAPI_ALGORITHMS);
        provider.requireType("client-authentication+jwt");
        provider.requireDpop(true);
        provider.requireNonce(true);
        provider.metadata(served -> {
            served.put("grant_types_supported", List.of(OAuthProvider.CLIENT_CREDENTIALS, OAuthProvider.REFRESH_TOKEN,
                    OAuthProvider.AUTHORIZATION_CODE));
            served.put("token_endpoint_auth_methods_supported", List.of("private_key_jwt"));
            return served;
        });
    }
}
