package io.descoped.dc.core.engine;

import com.nimbusds.jose.jwk.RSAKey;
import io.descoped.dc.api.error.ExecutionException;
import io.descoped.dc.api.model.auth.Audience;
import io.descoped.dc.api.signing.SigningKey;
import io.descoped.dc.core.credential.CredentialStore;
import io.descoped.dc.core.credential.SigningKeys;
import io.descoped.dc.core.value.Values;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.interfaces.RSAPublicKey;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;

/*
 * A client key is read again for each signature: one that cannot be read then fails the signature with a message that
 * names the login and the key, never what the key holds.
 */
class GrantSignerTest {

    @TempDir
    Path directory;

    @Test
    void thatAKeyThatCannotBeReadWhenItSignsFailsWithTheLogin() throws Exception {
        KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
        generator.initialize(2048);
        KeyPair pair = generator.generateKeyPair();
        String jwk = new RSAKey.Builder((RSAPublicKey) pair.getPublic()).privateKey(pair.getPrivate()).keyID("key-1")
                .build().toJSONString();
        Path file = directory.resolve("dc.secrets");
        Files.writeString(file, "client-key=" + jwk + "\n", StandardCharsets.UTF_8);
        CredentialStore store = CredentialStore.of(Map.of(
                "data.collector.secrets.provider", "safe-configuration",
                "data.collector.secrets.property-resource-path", file.toString()));
        try {
            SigningKey key = SigningKeys.of("client-key", store);
            // the key is gone from the secrets provider before it signs: the client is closed, as at the end of a
            // run, and opened again without it
            store.close();
            Files.writeString(file, "other=x\n", StandardCharsets.UTF_8);
            GrantSigner signer = new GrantSigner(null, store, Values.of(null));

            ExecutionException failure = assertThrows(ExecutionException.class,
                    () -> signer.assertion("provider", "client-1", Audience.ISSUER, "https://issuer.test", key,
                            "RS256"));

            assertEquals("The login 'provider' could not sign with its key: the key 'client-key' cannot be read: The"
                    + " secret 'client-key' is not in the worker's secrets provider", failure.getMessage());
            assertFalse(failure.getMessage().contains(jwk.substring(20, 60)), failure.getMessage());
        } finally {
            store.close();
        }
    }
}
