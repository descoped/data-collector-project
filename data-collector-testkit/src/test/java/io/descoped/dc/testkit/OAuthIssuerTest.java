package io.descoped.dc.testkit;

import io.descoped.dc.testkit.key.TestKey;
import io.descoped.dc.testkit.simulator.OAuthIssuer;
import io.descoped.dc.testkit.simulator.ScriptedSource.Answer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/*
 * The kit's OAuth issuer, as a run of dc meets it: an oauth login by the client credentials grant, its client proven by
 * a client secret or by a key (private_key_jwt) that a test made and gave the case as a secret of more than one line
 * (PEM), its token then sent to the source.
 */
class OAuthIssuerTest {

    static final String LOGIN = "https://login.example.test";
    static final String API = "https://api.example.test";
    static final String SECRET = "the client's secret";

    static String text(String proof) {
        return """
                specification RECORDS "Records by the client credentials grant" {
                  uses api 1, auth 1, jq 1
                  topic "records"

                  source "https://api.example.test"

                  auth api oauth {
                    issuer "https://login.example.test/tenant"
                    client id "dc-collector"
                    %s
                    grant client credentials
                  }

                  get records "/records" {
                    auth api
                    items jq '.records[]' key jq '.id' {
                      store record
                    }
                  }
                }
                """.formatted(proof);
    }

    static SpecificationCase loginCase(OAuthIssuer issuer) {
        SpecificationCase engineCase = SpecificationCase.open().scripted(LOGIN).scripted(API);
        engineCase.source().script(request -> issuer.serves(request) ? issuer.answer(request)
                : Answer.json(200, "{\"records\":[{\"id\":\"r1\"}]}"));
        engineCase.source().answerHeaders(request -> issuer.serves(request) ? issuer.headers(request) : Map.of());
        return engineCase;
    }

    static List<String> authorizations(SpecificationCase engineCase) {
        return engineCase.source().requests().stream().filter(request -> request.path().equals("/records"))
                .map(request -> request.header("Authorization")).toList();
    }

    @Test
    void aClientSecretGivesATokenThatGoesToTheSource(@TempDir Path directory) throws InterruptedException {
        OAuthIssuer issuer = new OAuthIssuer(LOGIN, "/tenant").client("dc-collector", SECRET);
        try (SpecificationCase engineCase = loginCase(issuer).secrets(directory, Map.of("client-pw", SECRET))
                .bindIssuers("client-pw", issuer.issuer())) {
            engineCase.run(text("client secret \"client-pw\"")).assertCompleted();

            assertEquals(1, issuer.issued());
            assertEquals(List.of(), issuer.refusals());
            assertEquals(List.of("Bearer access-token-1"), authorizations(engineCase));
            assertEquals(List.of("r1"), engineCase.positions("records"));
        }
    }

    @Test
    void aWrongClientSecretIsRefused(@TempDir Path directory) throws InterruptedException {
        OAuthIssuer issuer = new OAuthIssuer(LOGIN, "/tenant").client("dc-collector", SECRET);
        try (SpecificationCase engineCase = loginCase(issuer).secrets(directory, Map.of("client-pw", "another"))
                .bindIssuers("client-pw", issuer.issuer())) {
            Ending ending = engineCase.run(text("client secret \"client-pw\""));

            assertTrue(ending.isFailed());
            assertEquals(0, issuer.issued());
            assertEquals(List.of("invalid_client"), issuer.refusals());
            assertEquals(List.of(), authorizations(engineCase));
        }
    }

    @Test
    void aClientKeyAsPemSignsAnAssertionTheIssuerChecks(@TempDir Path directory) throws InterruptedException {
        TestKey key = TestKey.ec();
        OAuthIssuer issuer = new OAuthIssuer(LOGIN, "/tenant").clientKey("dc-collector", key.publicKey());
        try (SpecificationCase engineCase = loginCase(issuer).secrets(directory, Map.of("client-key", key.pem()))
                .bindIssuers("client-key", issuer.issuer())) {
            engineCase.run(text("client key \"client-key\"")).assertCompleted();

            assertEquals(List.of(), issuer.refusals());
            assertEquals(List.of("Bearer access-token-1"), authorizations(engineCase));
            Map<?, ?> header = (Map<?, ?>) issuer.assertions().getFirst().get("header");
            Map<?, ?> claims = (Map<?, ?>) issuer.assertions().getFirst().get("claims");
            assertEquals("ES256", header.get("alg"));
            assertEquals("dc-collector", claims.get("iss"));
            assertEquals(issuer.issuer(), claims.get("aud"));
        }
    }

    @Test
    void anIssuerThatHearsTheTokenEndpointGetsItAsTheAudience(@TempDir Path directory) throws InterruptedException {
        TestKey key = TestKey.rsa();
        OAuthIssuer issuer = new OAuthIssuer(LOGIN, "/tenant").clientKey("dc-collector", key.publicKey())
                .tokenEndpointAudience();
        try (SpecificationCase engineCase = loginCase(issuer).secrets(directory, Map.of("client-key", key.pem()))
                .bindIssuers("client-key", issuer.issuer())) {
            engineCase.run(text("client key \"client-key\"\n    audience token endpoint")).assertCompleted();

            Map<?, ?> claims = (Map<?, ?>) issuer.assertions().getFirst().get("claims");
            assertEquals(issuer.tokenEndpoint(), claims.get("aud"));
            assertEquals("PS256", ((Map<?, ?>) issuer.assertions().getFirst().get("header")).get("alg"));
        }
    }
}
