package io.descoped.dc.integration.signing;

import io.descoped.dc.api.signing.SignerProvider;
import io.descoped.dc.api.signing.SigningKey;
import io.descoped.dc.testkit.contract.SignerProviderContract;

import java.util.Map;

/*
 * The sample signer jws.sign holds to the contract of a provider of signers: it signs with the key it is given, and
 * shows neither the key nor its private key.
 */
class TestKeySignersContractTest extends SignerProviderContract {

    @Override
    protected SignerProvider provider() {
        return new TestKeySigners();
    }

    @Override
    protected Signing signing(String signer, String secret, SigningKey key) {
        return Signing.of(Map.of("key", key));
    }
}
