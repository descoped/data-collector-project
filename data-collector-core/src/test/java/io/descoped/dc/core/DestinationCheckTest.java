package io.descoped.dc.core;

import io.descoped.dc.core.executor.DestinationCheck;
import io.descoped.dc.core.executor.WorkerStatus;
import io.descoped.dc.test.server.TestServer;
import io.descoped.dc.test.server.TestServerExtension;
import io.descoped.dc.testkit.simulator.ScriptedSource.Answer;
import io.descoped.dc.testkit.Ending;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;

import javax.inject.Inject;
import java.net.URI;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/*
 * The destination check an application gives a worker (WorkerBuilder.destinationCheck): it is asked about an origin
 * before anything is sent there, on each of the ways dc reaches one, it is not asked about an origin the host mapping
 * sends elsewhere (here https://source.test), and it can only refuse. The origins it refuses here resolve nowhere: the
 * case's resolver gives a name no address but the one a test gives it, and a refused one is never sent to. Where a
 * fetcher of a plug-in connects, it is DestinationCheckFetcherTest of the samples, which have the scripted fetcher.
 */
@ExtendWith(TestServerExtension.class)
@Timeout(value = 60, unit = TimeUnit.SECONDS)
class DestinationCheckTest {

    // one page of the source, with more lines of the request
    static final String PAGE = """
            specification PAGE "a page" {
              uses api 1, jq 1%s
              topic "page"

              get page "https://source.test/page" {
                %s
                items jq '.items[]' key jq '.id' {
                  store item
                }
              }
            }
            """;

    static final String ITEMS = "{\"items\": [{\"id\": \"1\"}]}";

    @Inject
    TestServer testServer;

    // what the check was asked about
    final List<String> asked = new CopyOnWriteArrayList<>();

    final DestinationCheck refusing = origin -> {
        asked.add(origin.toString());
        return Optional.of("the test says no");
    };

    EngineCase engineCase(DestinationCheck check) {
        EngineCase engineCase = EngineCase.of(testServer);
        engineCase.source().script(_ -> Answer.json(ITEMS));
        engineCase.worker(builder -> builder.destinationCheck(check));
        return engineCase;
    }

    static void assertRefused(Ending ending, String origin) {
        assertEquals(WorkerStatus.FAILED, ending.status());
        String causes = ending.causes().toString();
        assertTrue(causes.contains("address.refused: " + origin + " may not be reached: the test says no"), causes);
    }

    @Test
    void thatARedirectIsAskedAboutAndAMappedOriginIsNot() throws Exception {
        try (EngineCase engineCase = engineCase(refusing)) {
            engineCase.source().script(_ -> Answer.text(302, ""));
            engineCase.source().answerHeaders(_ -> Map.of("Location", "https://elsewhere.test:8443/x?token=1"));

            Ending ending = engineCase.run(PAGE.formatted("", ""));

            assertRefused(ending, "https://elsewhere.test:8443");
            // the origin alone, never the path or the query
            assertEquals(List.of("https://elsewhere.test:8443"), asked);
            assertEquals(List.of("GET /page"), engineCase.source().lines());
        }
    }

    @Test
    void thatTheRequestsOfAnOAuthIssuerAreAskedAbout(@TempDir Path directory) throws Exception {
        try (EngineCase engineCase = engineCase(refusing)) {
            engineCase.secrets(directory, Map.of("client-secret", "a-client-secret"))
                    .bindIssuers("client-secret", "https://issuer.test");

            Ending ending = engineCase.run("""
                    specification CLIENT "a client of an OAuth provider" {
                      uses api 1, auth 1
                      topic "client"
                      source "https://source.test"

                      auth provider oauth {
                        issuer "https://issuer.test"
                        client id "client-1"
                        client secret "client-secret"
                        grant client credentials
                      }

                      get page "/page" {
                        auth provider
                      }
                    }
                    """);

            assertRefused(ending, "https://issuer.test");
            assertEquals(List.of("https://issuer.test"), asked);
            assertEquals(List.of(), engineCase.source().lines());
        }
    }

    @Test
    void thatRobotsTxtIsAskedAboutBeforeACrawlStarts() throws Exception {
        try (EngineCase engineCase = engineCase(refusing)) {
            Ending ending = engineCase.run("""
                    specification SITE "a site" {
                      uses api 1, crawl 1
                      topic "site"
                      source "https://www.site.test"
                      crawl site "/" {
                        within "/"
                        sitemaps from robots
                      }
                    }
                    """);

            assertRefused(ending, "https://www.site.test");
            assertEquals(List.of("https://www.site.test"), asked);
        }
    }

    // it can only refuse: a link to a private address that it lets through is refused by the guard as without it
    @Test
    void thatACheckThatRefusesNothingIsNoWayAroundTheGuard() throws Exception {
        try (EngineCase engineCase = engineCase(_ -> Optional.empty())) {
            engineCase.settings().resolve("intranet.test", "10.1.2.3");
            engineCase.source().script(_ -> Answer.text(302, ""));
            engineCase.source().answerHeaders(_ -> Map.of("Location", "https://intranet.test/x"));

            Ending ending = engineCase.run(PAGE.formatted("", ""));

            assertEquals(WorkerStatus.FAILED, ending.status());
            assertTrue(ending.causes().toString().contains("a private address"), ending.causes()::toString);
        }
    }

    @Test
    void thatACheckThatFailsRefuses() throws Exception {
        DestinationCheck failing = (URI _) -> {
            throw new IllegalStateException("a message of the application");
        };
        try (EngineCase engineCase = engineCase(failing)) {
            engineCase.source().script(_ -> Answer.text(302, ""));
            engineCase.source().answerHeaders(_ -> Map.of("Location", "https://elsewhere.test/x"));

            Ending ending = engineCase.run(PAGE.formatted("", ""));

            assertEquals(WorkerStatus.FAILED, ending.status());
            String causes = ending.causes().toString();
            assertTrue(causes.contains("address.refused") && causes.contains("IllegalStateException"), causes);
            assertTrue(!causes.contains("a message of the application"), causes);
        }
    }

    @Test
    void thatACheckThatGivesNoAnswerRefuses() throws Exception {
        try (EngineCase engineCase = engineCase((URI _) -> null)) {
            engineCase.source().script(_ -> Answer.text(302, ""));
            engineCase.source().answerHeaders(_ -> Map.of("Location", "https://elsewhere.test/x"));

            Ending ending = engineCase.run(PAGE.formatted("", ""));

            assertEquals(WorkerStatus.FAILED, ending.status());
            String causes = ending.causes().toString();
            assertTrue(causes.contains("address.refused") && causes.contains("gave no answer"), causes);
        }
    }
}
