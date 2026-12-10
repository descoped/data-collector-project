package io.descoped.dc.core;

import io.descoped.dc.core.executor.WorkerStatus;
import io.descoped.dc.test.server.TestServer;
import io.descoped.dc.test.server.TestServerExtension;
import io.descoped.dc.testkit.simulator.ScriptedSource;
import io.descoped.dc.testkit.simulator.ScriptedSource.Answer;
import io.descoped.dc.test.simulator.Simulator;
import io.descoped.dc.testkit.Ending;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import javax.inject.Inject;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/*
 * The address guard on the first hop of a request: a host the text writes (the source's, one a request's URL writes in
 * full up to its host, a limits for block's, a login's origins and issuer) is the author's, and only a metadata
 * address is refused there; a host a value fills in, here a link the source's answer gives, is the source's data, and
 * is refused on any address dc must not reach, unless the operator allows it. The case's resolver gives each name its
 * addresses: no real name is resolved.
 *
 * The scripted source answers for https://source.test; the test server is at 127.0.0.1, which the client reaches
 * whatever the case's resolver tells the guard. The cases that follow a link allow real requests, so that the guard is
 * what answers for an origin they do not map, not the test kit.
 */
@ExtendWith(TestServerExtension.class)
class AddressGuardRunTest {

    // a list of the source whose items give a link, which a function fetches; the blank is more of the text
    static final String SPECIFICATION = """
            specification LINKS "links" {
              uses api 1, jq 1
              topic "links"
              source "https://source.test" {
              }

              get list "/items" {
                items jq '.items[]' key jq '.id' {
                  call detail(link = jq '.link')
                }
              }

              get detail(link) "${link}" {
                store detail
              }
              %s
            }
            """;

    @Inject
    TestServer testServer;

    // the URL of the scripted source's /landing on the test server, with the host given
    String landing(String host) {
        String url = testServer.testURL(Simulator.CONTEXT_PATH + "/" + ScriptedSource.NAME + "/landing");
        return url.replace("://127.0.0.1:", "://" + host + ":");
    }

    // a case whose list gives one item with the link
    EngineCase engineCase(String link) {
        EngineCase engineCase = EngineCase.of(testServer);
        engineCase.allowRealRequests();
        engineCase.source().script(request -> "/items".equals(request.path())
                ? Answer.json("{\"items\": [{\"id\": \"1\", \"link\": \"" + link + "\"}]}")
                : Answer.json("{\"id\": \"detail\"}"));
        return engineCase;
    }

    // a link to a private, loopback or metadata address is refused before it is sent, naming the origin and the kind,
    // never the address
    @ParameterizedTest
    @CsvSource({
            "https://intranet.test/x, a private address",
            "http://127.0.0.1:1/x, a loopback address",
            "https://sneaky.test/x, metadata service",
            "http://169.254.169.254/latest, metadata service"})
    @Timeout(60)
    void thatALinkToAnAddressDcMustNotReachIsRefused(String link, String kind) throws Exception {
        try (EngineCase engineCase = engineCase(link)) {
            engineCase.settings().resolve("intranet.test", "10.1.2.3").resolve("sneaky.test", "169.254.169.254");
            Ending ending = engineCase.run(SPECIFICATION.formatted(""));

            assertEquals(WorkerStatus.FAILED, ending.status());
            assertEquals(List.of("GET /items"), engineCase.source().lines());
            String causes = ending.causes().toString();
            assertTrue(causes.contains("address.refused") && causes.contains(kind), causes);
            assertFalse(causes.contains("10.1.2.3"), causes);
        }
    }

    // a link to a host whose addresses are public passes: here localhost, which the case's resolver tells the guard is
    // a public address, and which the client reaches on the test server
    @Test
    @Timeout(60)
    void thatALinkToAPublicAddressPasses() throws Exception {
        try (EngineCase engineCase = engineCase(landing("localhost"))) {
            engineCase.settings().resolve("localhost", "192.0.2.10");
            Ending ending = engineCase.run(SPECIFICATION.formatted(""));

            assertEquals(WorkerStatus.COMPLETED, ending.status(), ending.causes()::toString);
            assertEquals(List.of("GET /items", "GET /landing"), engineCase.source().lines());
        }
    }

    // a link to a host the text writes in full elsewhere, here in the URL of another request, is the author's: its
    // loopback address passes
    @Test
    @Timeout(60)
    void thatALinkToAHostTheTextWritesPasses() throws Exception {
        try (EngineCase engineCase = engineCase(landing("localhost"))) {
            engineCase.settings().resolve("localhost", "127.0.0.1");
            Ending ending = engineCase.run(SPECIFICATION.formatted("""

                      get own "http://localhost/status" {
                        items jq '.items[]' key jq '.id' {
                          store status
                        }
                      }"""));

            assertEquals(WorkerStatus.COMPLETED, ending.status(), ending.causes()::toString);
            assertEquals(List.of("GET /items", "GET /landing"), engineCase.source().lines());
        }
    }

    // the operator's allow list lets a link reach a deployment's own private service: here the test server on the
    // loopback address, which is refused without it
    @ParameterizedTest
    @CsvSource({"'', FAILED", "127.0.0.0/8, COMPLETED", "'10.0.0.0/8, 127.0.0.1', COMPLETED"})
    @Timeout(60)
    void thatTheAllowListLetsALinkToAPrivateAddressPass(String allowed, WorkerStatus status) throws Exception {
        try (EngineCase engineCase = engineCase(landing("127.0.0.1"))) {
            engineCase.settings().configure("data.collector.http.allowed-addresses", allowed);
            Ending ending = engineCase.run(SPECIFICATION.formatted(""));

            assertEquals(status, ending.status(), ending.causes()::toString);
            if (status == WorkerStatus.COMPLETED) {
                assertEquals(List.of("GET /items", "GET /landing"), engineCase.source().lines());
            } else {
                assertEquals(List.of("GET /items"), engineCase.source().lines());
                assertTrue(ending.causes().toString().contains("a loopback address"), ending.causes()::toString);
            }
        }
    }

    // a private host the text writes in full, a deployment's own service, passes with no allow list
    @Test
    @Timeout(60)
    void thatAPrivateHostTheTextWritesPasses() throws Exception {
        try (EngineCase engineCase = EngineCase.of(testServer)) {
            engineCase.source().script(_ -> Answer.json("{\"items\": [{\"id\": \"1\"}]}"));
            Ending ending = engineCase.run("""
                    specification OWN "own" {
                      uses api 1, jq 1
                      topic "own"

                      get list "%s" {
                        items jq '.items[]' key jq '.id' {
                          store item
                        }
                      }
                    }
                    """.formatted(landing("127.0.0.1")));

            assertEquals(WorkerStatus.COMPLETED, ending.status(), ending.causes()::toString);
            assertEquals(List.of("GET /landing"), engineCase.source().lines());
        }
    }
}
