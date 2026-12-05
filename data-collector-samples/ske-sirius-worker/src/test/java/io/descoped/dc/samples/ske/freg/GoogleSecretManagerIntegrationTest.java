package io.descoped.dc.samples.ske.freg;

import io.descoped.secrets.api.Secret;
import io.descoped.secrets.api.SecretManagerClient;
import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertTrue;

class GoogleSecretManagerIntegrationTest {

    // Application Default Credentials (gcloud auth application-default login), or the metadata server on Google Cloud
    @Disabled("Needs Google Cloud credentials for Secret Manager")
    @Test
    void loadSecrets() {
        Map<String, String> providerConfiguration = Map.of(
                "secrets.provider", "google-secret-manager",
                "secrets.project-id", "descoped-team"
        );

        try (SecretManagerClient client = SecretManagerClient.create(providerConfiguration)) {
            for (String name : List.of("ssb-prod-p12-certificate", "ssb-prod-p12-passphrase",
                    "rawdata-prod-freg-encryption-key", "rawdata-prod-freg-encryption-salt")) {
                try (Secret secret = client.read(name)) {
                    assertTrue(secret.length() > 0, name);
                }
            }
        }
    }
}
