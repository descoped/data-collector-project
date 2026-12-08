package io.descoped.dc.samples.engine;

import io.descoped.dc.api.plan.PlanException;
import io.descoped.dc.core.executor.SpecificationCheck;
import io.descoped.dc.core.executor.Worker;
import io.descoped.dc.samples.ExampleSpecifications;
import io.descoped.dc.test.fetch.ScriptedFetcher;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * A journey runs in a browser session of its fetcher: the test fetcher {@link ScriptedFetcher} ({@code scripted 1}),
 * registered in this module's test resources as a deployment registers its own, offers none, so a journey through it
 * is refused before the run ({@code journey.no-sessions}), and no worker is built.
 */
class JourneyFetcherTest {

    static final String SPECIFICATION = """
            specification BANK "A bank's accounts" {
              uses api 1, journey 1, css 1, scripted 1
              topic "bank-accounts"
              source "https://bank.example.test"

              journey login "/logg-inn" {
                fetch with scripted()
                type css '#ssn' from secret 'bank.ssn'
                click css 'button[type=submit]'
                wait for url "/oversikt" up to 2m
                items css '.account' key css '.number' {
                  store account
                }
              }
            }
            """;

    @Test
    void aJourneyThroughAFetcherWithoutSessionsIsRefused() {
        assertEquals(List.of("journey.no-sessions login fetch"),
                SpecificationCheck.of(ExampleSpecifications.read("bank.dc", SPECIFICATION)).diagnostics().stream()
                        .map(diagnostic -> diagnostic.code() + " " + diagnostic.address() + " " + diagnostic.field())
                        .toList());
        assertThrows(PlanException.class, () -> Worker.newBuilder()
                .specification(ExampleSpecifications.read("bank.dc", SPECIFICATION))
                .build());
    }
}
