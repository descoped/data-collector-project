package io.descoped.dc.simulator.helseid;

import io.descoped.dc.testkit.simulator.OAuthIssuer;

import java.util.List;
import java.util.Map;

/**
 * An issuer of HelseID's shape (Norsk helsenett), as its public documentation has it, on the test kit's
 * {@link OAuthIssuer}: client authentication by {@code private_key_jwt} alone, of {@code typ}
 * {@code client-authentication+jwt}, signed with PS256, ES256 or EdDSA; the client credentials, refresh token and
 * authorization code grants; and a DPoP proof with every token request, with the issuer's nonce. A change a test makes
 * to the metadata ({@link #metadata(java.util.function.UnaryOperator)}) is made to the metadata of this shape.
 * <p>
 * It is a simulated source of the kit's issuer's origin ({@link OAuthIssuer#ISSUER}), which a case serves
 * ({@code SpecificationCase.serve}). One instance for each test.
 */
public final class HelseIdIssuer extends OAuthIssuer {

    /**
     * An issuer of HelseID's shape at the kit's issuer's origin, with no client registered.
     */
    public HelseIdIssuer() {
        algorithms(FAPI_ALGORITHMS);
        requireType("client-authentication+jwt");
        requireDpop(true);
        requireNonce(true);
    }

    /**
     * The kit's metadata of an issuer, with HelseID's grants and its one method of client authentication.
     *
     * @return the metadata
     */
    @Override
    protected Map<String, Object> metadata() {
        Map<String, Object> metadata = super.metadata();
        metadata.put("grant_types_supported", List.of(CLIENT_CREDENTIALS, REFRESH_TOKEN, AUTHORIZATION_CODE));
        metadata.put("token_endpoint_auth_methods_supported", List.of("private_key_jwt"));
        return metadata;
    }
}
