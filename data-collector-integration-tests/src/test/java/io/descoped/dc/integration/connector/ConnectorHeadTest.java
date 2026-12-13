package io.descoped.dc.integration.connector;

import io.descoped.dc.api.connector.Ask;
import io.descoped.dc.integration.signing.TestSigners;
import io.descoped.dc.test.connector.ProbeConnector;
import io.descoped.dc.testkit.simulator.OAuthIssuer;
import io.descoped.dc.testkit.simulator.ScriptedSource;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * A walk's {@link Ask#head(String) HEAD} on the probe ({@link ProbeConnector}): it is sent, signed, proven and read as
 * the method it is, a {@code HEAD}, and its answer has no body whose size could say that the host is blocked.
 */
class ConnectorHeadTest {

    private static final String SECRET = "head-s3cr3t";

    private static final String SIGNED = """
            specification PROBE "Probe a HEAD that is signed" {
              uses api 1, hmac 1, probe 1
              topic "probe"
              source "https://source.test" {
                signed by hmac.sha256(keyId = 'head-key', secret = setting 'hmac.secret')
              }

              probe walk {
                note "head"
              }
            }
            """;

    private static final String DPOP = """
            specification PROBE "Probe a HEAD with a DPoP proof" {
              uses api 1, auth 1, probe 1
              topic "probe"
              source "https://source.test"

              auth graph oauth {
                issuer "https://login-head.test/tenant-h"
                client id "dc-head"
                client secret "head-secret"
                grant client credentials
                bind dpop
              }

              probe walk {
                auth graph
                note "head"
              }
            }
            """;

    private static final String LIMITED = """
            specification PROBE "Probe a HEAD of a host that blocks stubs" {
              uses api 1, probe 1
              topic "probe"
              source "https://source.test" {
                limits {
                  blocked when body under 1 KB
                }
              }

              probe walk {
                note "head"
              }
            }
            """;

    @TempDir
    Path secrets;

    // the signer signs the method the request is sent with
    @Test
    void aHeadIsSignedAsAHead() throws InterruptedException {
        try (ConnectorCase engineCase = ConnectorCase.of()) {
            engineCase.configure("data.collector.settings.hmac.secret", SECRET);
            AtomicInteger status = new AtomicInteger();
            ProbeConnector.walk(context -> status.set(context.send(Ask.head("/head?x=1")).status()));
            engineCase.source().script(request -> ScriptedSource.Answer.json("{}"));
            engineCase.run(SIGNED).assertCompleted();

            List<ScriptedSource.Received> requests = engineCase.source().requests();
            assertEquals(List.of("HEAD /head?x=1"), requests.stream().map(ScriptedSource.Received::line).toList());
            ScriptedSource.Received head = requests.getFirst();
            assertEquals(TestSigners.signature(SECRET, "HEAD", "/head?x=1", head.header(TestSigners.NONCE),
                    new byte[0]), head.header(TestSigners.SIGNATURE), "the signature is of a HEAD");
            assertEquals(200, status.get());
        }
    }

    // the DPoP proof names the method the request is sent with
    @Test
    void aHeadCarriesADpopProofOfAHead() throws InterruptedException {
        OAuthIssuer issuer = new OAuthIssuer("https://login-head.test", "/tenant-h")
                .client("dc-head", "the head secret").tokenPrefix("head-token");
        try (ConnectorCase engineCase = ConnectorCase.of()) {
            engineCase.serve(issuer)
                    .secrets(secrets, Map.of("head-secret", "the head secret"))
                    .bindIssuers("head-secret", issuer.issuer());
            List<String> refusals = new ArrayList<>();
            engineCase.source().script(request -> {
                var refusal = issuer.proofRefusal(request.header("DPoP"), request.method(),
                        "https://source.test" + request.path(), request.header("Authorization"));
                refusal.ifPresent(refusals::add);
                return refusal.isPresent() ? ScriptedSource.Answer.json(401, "{\"error\": \"invalid_dpop_proof\"}")
                        : ScriptedSource.Answer.json("{}");
            });
            AtomicInteger status = new AtomicInteger();
            ProbeConnector.walk(context -> status.set(context.send(Ask.head("/head")).status()));
            engineCase.run(DPOP);

            assertEquals(List.of(), refusals);
            assertEquals(200, status.get());
        }
    }

    // a HEAD has no body: its size is not read, so it is no stub page
    @Test
    void aHeadIsNoStubPageOfAHostThatBlocksStubs() throws InterruptedException {
        try (ConnectorCase engineCase = ConnectorCase.of()) {
            AtomicInteger status = new AtomicInteger();
            ProbeConnector.walk(context -> status.set(context.send(Ask.head("/head")).status()));
            engineCase.source().script(request -> ScriptedSource.Answer.json("{}"));
            engineCase.run(LIMITED).assertCompleted();

            assertEquals(List.of("HEAD /head"),
                    engineCase.source().requests().stream().map(ScriptedSource.Received::line).toList());
            assertEquals(200, status.get());
        }
    }
}
