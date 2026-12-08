package io.descoped.dc.core.compile;

import io.descoped.dc.api.fetch.FetchRequest;
import io.descoped.dc.api.fetch.Fetched;
import io.descoped.dc.api.fetch.Fetcher;
import io.descoped.dc.api.fetch.FetcherContext;
import io.descoped.dc.api.fetch.FetcherOption;
import io.descoped.dc.api.fetch.FetcherProvider;
import io.descoped.dc.api.model.FeatureVersion;
import io.descoped.dc.api.model.Fetch;
import io.descoped.dc.api.plan.StepAddress;
import io.descoped.dc.core.TextModels;
import io.descoped.dc.core.executor.DryRun;
import io.descoped.dc.core.executor.DryRunRefusedException;
import io.descoped.dc.core.executor.SpecificationCheck;
import io.descoped.dc.core.fetch.FetcherProviders;
import io.descoped.dc.core.language.TestFeatures;
import io.descoped.dc.core.query.QueryLanguages;
import io.descoped.dc.core.signing.SignerProviders;
import io.descoped.dc.core.value.FunctionProviders;
import io.descoped.dc.dsl.language.SpecCodes;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The checks of a journey, each code from a text: what the checks of a journey report, by code, address and field,
 * and the check of its fetcher, which must offer sessions. No fetcher is installed in this module, so a whole check of
 * a journey ends at its fetcher; the samples check one that passes every step, and run it (JourneyRunTest).
 */
class JourneyChecksTest {

    // the example of the language, through a fetcher of the test's
    static final String BANK = """
            specification BANK "A bank's accounts" {
              uses api 1, journey 1, auth 1, css 1, browser 1
              topic "bank-accounts"
              parameter user = setting 'bank.user'
              source "https://bank.example.no"
              auth bank from login {
                for "https://api.bank.example.no"
              }

              journey login "/logg-inn" {
                fetch with browser()
                type css '#ssn' from secret 'bank.ssn'
                click css 'button[type=submit]'
                wait for url "/oversikt" up to 2m
                items css '.account' key css '.number' {
                  store account
                  call transactions(account = css '.number')
                }
              }

              get transactions(account) "https://api.bank.example.no/konto/${account}/transaksjoner" {
                auth bank
                store transactions
              }
            }
            """;

    private static List<String> found(String text) {
        return JourneyChecks.check(TextModels.read(text)).stream()
                .map(diagnostic -> diagnostic.code() + " " + diagnostic.address() + " " + diagnostic.field())
                .toList();
    }

    @Test
    void theExampleChecksClean() {
        assertEquals(List.of(), found(BANK));
    }

    @Test
    void aJourneyIsTheStart() {
        String text = BANK.replace("""
                  journey login "/logg-inn" {""", """
                  get first "/first" {
                    store first
                  }

                  journey login "/logg-inn" {""");
        assertEquals(List.of(JourneyCodes.NOT_START + " login null"), found(text));
    }

    @Test
    void aSelectorIsOneQueryOfCss() {
        String text = BANK.replace("uses api 1,", "uses api 1, jq 1,")
                .replace("click css 'button[type=submit]'", """
                        click jq '.a'
                            select css 'a' | css 'b' option "nb"
                            wait for css 'main' up to 1s""");
        assertEquals(List.of(JourneyCodes.SELECTOR_NOT_CSS + " login:browserSteps[1] target",
                JourneyCodes.SELECTOR_NOT_CSS + " login:browserSteps[2] target"), found(text));
    }

    // only a type types a secret: a URL, an option or a text that reads a setting, a call or a secret, directly or
    // through a parameter, or through the source's URL, is refused
    @Test
    void noValueButATypesSecretReadsASecret() {
        String text = BANK.replace("click css 'button[type=submit]'", """
                go to "/user/${user}"
                    select css '#lang' option secret 'bank.lang'
                    wait for text "${user}" up to 1s
                    wait for url "https://bank.example.no/ok" up to 1s""");
        assertEquals(List.of(JourneyCodes.SECRET + " login:browserSteps[1] url",
                JourneyCodes.SECRET + " login:browserSteps[2] option",
                JourneyCodes.SECRET + " login:browserSteps[3] until"), found(text));
        String throughSource = BANK.replace("source \"https://bank.example.no\"",
                "source \"https://${user}.example.no\"");
        assertEquals(List.of(JourneyCodes.SECRET + " login url", JourneyCodes.SECRET + " login:browserSteps[2] until"),
                found(throughSource));
    }

    // a journey through a fetcher without sessions is refused; one with sessions passes; http is never named
    @Test
    void theFetcherOfAJourneyOffersSessions() {
        QueryLanguages languages = QueryLanguages.installed();
        FunctionProviders functions = FunctionProviders.of(List.of());
        TextTable table = new TextTable(languages, functions, SignerProviders.of(List.of()),
                FetcherProviders.of(List.of(new Provider("plain", false), new Provider("sessions", true))),
                Set.of("api", "journey", "plain", "sessions"), TestFeatures.of(languages, functions));
        StepAddress at = StepAddress.of("login");
        table.session(at, new Fetch("sessions", Map.of()), false);
        assertEquals(List.of(), table.diagnostics());
        table.session(at, new Fetch("plain", Map.of()), false);
        table.session(at, new Fetch("http", Map.of()), false);
        table.session(at, new Fetch("other", Map.of()), false);
        assertEquals(List.of(JourneyCodes.NO_SESSIONS + " login fetch", FetchCodes.UNKNOWN + " login fetch",
                        SpecCodes.NOT_IN_USES + " login fetch"),
                table.diagnostics().stream().map(diagnostic -> diagnostic.code() + " " + diagnostic.address() + " "
                        + diagnostic.field()).toList());
    }

    // the whole check stops at the fetcher, which this module does not have; a dry run of a journey is refused before
    @Test
    void aWholeCheckEndsAtTheFetcherAndADryRunIsRefused() {
        List<String> codes = SpecificationCheck.of(TextModels.read(BANK)).diagnostics().stream()
                .map(diagnostic -> diagnostic.code()).toList();
        assertEquals(List.of(SpecCodes.UNKNOWN_FEATURE), codes);
        DryRunRefusedException refused = assertThrows(DryRunRefusedException.class, () -> DryRun.run(
                TextModels.read(BANK), "login", new DryRun.SavedResponse(200, Map.of(),
                        "<html></html>".getBytes(StandardCharsets.UTF_8)), Map.of(), Map.of(), Map.of()));
        assertTrue(refused.getMessage().contains("journey"), refused.getMessage());
    }

    private record Provider(String name, boolean sessions) implements FetcherProvider {

        @Override
        public FeatureVersion version() {
            return FeatureVersion.of(1);
        }

        @Override
        public String meaning() {
            return "A fetcher of the test.";
        }

        @Override
        public List<FetcherOption> options() {
            return List.of();
        }

        @Override
        public Fetcher open(FetcherContext context) {
            return new Fetcher() {
                @Override
                public Fetched fetch(FetchRequest request) throws IOException {
                    throw new IOException("the test fetches nothing");
                }
            };
        }
    }
}
