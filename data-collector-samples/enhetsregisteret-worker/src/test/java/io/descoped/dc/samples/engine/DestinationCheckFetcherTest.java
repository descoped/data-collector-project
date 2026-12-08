package io.descoped.dc.samples.engine;

import io.descoped.dc.core.executor.DestinationCheck;
import io.descoped.dc.core.executor.WorkerStatus;
import io.descoped.dc.test.fetch.ScriptedFetcher;
import io.descoped.dc.test.server.TestServer;
import io.descoped.dc.test.server.TestServerExtension;
import io.descoped.dc.testkit.Ending;
import io.descoped.dc.testkit.SpecificationCase;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.extension.ExtendWith;

import javax.inject.Inject;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The destination check of a worker where a fetcher of a plug-in connects: the request it is given and the URL a
 * journey opens are refused before it is called, and it is told no about a URL it asks dc about. What dc itself sends
 * is data-collector-core's {@code DestinationCheckTest}.
 */
@ExtendWith(TestServerExtension.class)
@Timeout(value = 60, unit = TimeUnit.SECONDS)
class DestinationCheckFetcherTest {

    static final String PAGE = """
            specification PAGE "a page" {
              uses api 1, jq 1, scripted 1
              topic "page"

              get page "%s" {
                fetch with scripted(%s)
                items jq '.items[]' key jq '.id' {
                  store item
                }
              }
            }
            """;

    @Inject
    TestServer testServer;

    final String journal = UUID.randomUUID().toString();

    // what the check was asked about
    final List<String> asked = new CopyOnWriteArrayList<>();

    final DestinationCheck refusing = origin -> {
        asked.add(origin.toString());
        return Optional.of("the test says no");
    };

    SpecificationCase fetching() {
        return SpecificationCase.of(testServer)
                .configure(ScriptedFetcher.JOURNAL_KEY, journal)
                .worker(builder -> builder.destinationCheck(refusing));
    }

    static void assertRefused(Ending ending) {
        assertEquals(WorkerStatus.FAILED, ending.status());
        String causes = ending.causes().toString();
        assertTrue(causes.contains("address.refused: https://elsewhere.test may not be reached: the test says no"),
                causes);
    }

    @Test
    void thatTheRequestAFetcherIsGivenIsRefusedBeforeItIsCalled() throws InterruptedException {
        try (SpecificationCase pages = fetching()) {
            assertRefused(pages.run(PAGE.formatted("https://elsewhere.test/page", "")));

            assertEquals(List.of(), ScriptedFetcher.journal(journal).calls());
        }
    }

    @Test
    void thatAFetcherThatAsksDcAboutAUrlIsToldOfTheRefusal() throws InterruptedException {
        try (SpecificationCase pages = fetching()) {
            pages.run(PAGE.formatted(SpecificationCase.ORIGIN + "/page",
                    "asks = 'https://elsewhere.test/x', body = '{\"items\": []}'")).assertCompleted();

            assertEquals(List.of(false), ScriptedFetcher.journal(journal).reached());
            assertEquals(List.of("https://elsewhere.test"), asked);
        }
    }

    @Test
    void thatAUrlAJourneyOpensIsRefusedBeforeTheSessionIs() throws InterruptedException {
        try (SpecificationCase journeys = fetching()
                .configure("data.collector.journey.allowed-origins", "https://elsewhere.test")) {
            assertRefused(journeys.run("""
                    specification JOURNEY "a journey" {
                      uses api 1, journey 1, css 1, scripted 1
                      topic "journey"

                      journey open "https://elsewhere.test/login" {
                        fetch with scripted()
                        click css 'button'
                        items css '.account' key css '.number' {
                          store item
                        }
                      }
                    }
                    """));

            assertEquals(0, ScriptedFetcher.journal(journal).sessions());
        }
    }
}
