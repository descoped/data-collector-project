package io.descoped.dc.core;

import io.descoped.dc.api.plan.PlanException;
import io.descoped.dc.core.executor.WorkerStatus;
import io.descoped.dc.core.health.HealthWorkerMonitor;
import io.descoped.dc.core.health.HealthWorkerResource;
import io.descoped.dc.core.observer.EngineObservers;
import io.descoped.dc.core.util.CommonUtils;
import io.descoped.dc.test.server.TestServer;
import io.descoped.dc.test.server.TestServerExtension;
import io.descoped.dc.testkit.simulator.ScriptedSource.Answer;
import io.descoped.dc.testkit.Ending;
import io.descoped.dc.testkit.Message;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.extension.ExtendWith;

import javax.inject.Inject;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/*
 * A secret never reaches what a caller of a run sees, written as text (EngineCase): the failure of a run and its causes
 * (the health output shows them), a refusal of the worker and its diagnostics, the health of a run and the manifests
 * of the stream: a page that does not parse is given by its size, or by the place where an item stream stopped, a
 * refusal names no URL, header value or body, and
 * the request headers of the run's health and manifests are masked.
 */
@ExtendWith(TestServerExtension.class)
class MaskingPinsTest {

    static final String TOKEN = "eyJhbGciOiJSUzI1NiJ9.secret-token-value";
    // an entry, then an entry that is never closed, its id the token
    static final byte[] BROKEN = ("<root><entry><id>1</id></entry><entry><id>" + TOKEN).getBytes(StandardCharsets.UTF_8);

    // a page whose items are split by the blank
    static final String PAGE = """
            specification MASKING "a page that does not parse" {
              uses api 1, jq 1, xpath 1, regex 1
              topic "masking"

              get page "https://source.test/page" {
                items %s key xpath '/entry/id' {
                  store entry
                }
              }
            }
            """;

    @Inject
    TestServer testServer;

    // the page is XML that is not closed and holds a token: the run fails, and neither the failure, nor its causes,
    // nor their stack trace hold the token; a cause says of the document what is given, a number
    void assertNotShown(String items, String given) throws Exception {
        try (EngineCase engineCase = EngineCase.of(testServer)) {
            engineCase.source().script(request -> new Answer(200, "application/xml", BROKEN, Duration.ZERO));

            Ending ending = engineCase.run(PAGE.formatted(items));

            assertEquals(WorkerStatus.FAILED, ending.status());
            List<String> causes = ending.causes();
            assertFalse(causes.stream().anyMatch(cause -> cause.contains(TOKEN)), causes::toString);
            assertFalse(CommonUtils.captureStackTrace(ending.failure()).contains(TOKEN));
            assertTrue(causes.stream().anyMatch(cause -> cause.contains(given)), causes::toString);
            assertEquals(List.of(), engineCase.positions("masking"));
        }
    }

    @Test
    @Timeout(120)
    void thatAPageThatXPathCannotParseIsGivenBySizeOnly() throws Exception {
        assertNotShown("xpath '/root/entry'", BROKEN.length + " bytes");
    }

    @Test
    @Timeout(120)
    void thatAPageThatXmlItemsCannotParseIsGivenByItsPlaceOnly() throws Exception {
        assertNotShown("xml-items", "Error reading the XML tokens: XMLStreamException at line 1, column ");
    }

    // a text whose URL, headers and body hold secrets, and that calls a function it does not have: the worker refuses
    // it, and neither the refusal nor its diagnostics hold a secret
    @Test
    @Timeout(120)
    void thatARefusalNamesNoUrlHeaderValueOrBody() {
        try (EngineCase engineCase = EngineCase.of(testServer)) {
            PlanException refusal = assertThrows(PlanException.class, () -> engineCase.start("""
                    specification MASKING "a refused text" {
                      uses api 1
                      topic "masking"
                      source "https://secret.example" {
                        header Authorization = "Bearer s3cr3t-header"
                      }

                      post list "https://secret.example/api?api_key=k3y-in-url" {
                        header x-secret = "s3cr3t-request-header"
                        body text "s3cr3t-body"
                        call missing()
                      }
                    }
                    """));

            String shown = refusal.getMessage() + refusal.diagnostics();
            for (String secret : List.of("s3cr3t-header", "k3y-in-url", "s3cr3t-request-header", "s3cr3t-body")) {
                assertFalse(shown.contains(secret), () -> secret + " in " + shown);
            }
            assertTrue(shown.contains("check.unknown-function"), shown);
            assertEquals(List.of(), engineCase.source().lines());
        }
    }

    // the token of an Authorization header is sent, but the run's health shows the header masked, and so does the
    // manifest of each stored item
    @Test
    @Timeout(120)
    void thatTheHealthAndTheManifestsMaskASecretHeader() throws Exception {
        try (EngineCase engineCase = EngineCase.of(testServer)) {
            engineCase.source().script(request -> Answer.json("""
                    {"items": [{"id": "1"}]}"""));
            AtomicReference<HealthWorkerMonitor> monitor = new AtomicReference<>();
            Ending ending;
            try {
                ending = engineCase.start("""
                        specification MASKING "a secret header" {
                          uses api 1, jq 1
                          topic "masking"
                          source "https://source.test" {
                            header Authorization = "Bearer s3cr3t-token"
                          }

                          get list "https://source.test/list" {
                            items jq '.items[]' key jq '.id' {
                              store item
                            }
                          }
                        }
                        """, workerId -> {
                    HealthWorkerMonitor health = new HealthWorkerResource(workerId, null).getMonitor();
                    EngineObservers.instance().add(health);
                    monitor.set(health);
                }).awaitEnd();
            } finally {
                // also when the run does not end: the monitor must not hear the tests after this one
                if (monitor.get() != null) {
                    EngineObservers.instance().remove(monitor.get());
                }
            }

            assertEquals(WorkerStatus.COMPLETED, ending.status());
            assertEquals("Bearer s3cr3t-token", engineCase.source().requests().getFirst().header("Authorization"), "it is sent");
            String health = String.valueOf(monitor.get().build().requestInfo.requestHeaders);
            assertFalse(health.contains("s3cr3t-token"), health);
            assertTrue(health.contains("Authorization"), health);
            Message message = engineCase.messages("masking").getFirst();
            String manifest = message.text("manifest.json");
            assertFalse(manifest.contains("s3cr3t-token"), manifest);
            assertTrue(manifest.contains("****"), manifest);
        }
    }
}
