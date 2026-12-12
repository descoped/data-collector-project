package io.descoped.dc.integration.signing;

import io.descoped.dc.api.signing.SignerProvider;
import io.descoped.dc.api.signing.SigningKey;
import io.descoped.dc.testkit.contract.SignerProviderContract;

import java.util.Map;

/*
 * The sample signer hmac.sha256 holds to the contract of a provider of signers: a secret it is given signs, and is
 * never shown.
 */
class TestSignersContractTest extends SignerProviderContract {

    @Override
    protected SignerProvider provider() {
        return new TestSigners();
    }

    @Override
    protected Signing signing(String signer, String secret, SigningKey key) {
        return Signing.of(Map.of("keyId", "contract-key-id", "secret", secret));
    }
}
