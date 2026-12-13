package io.descoped.dc.core.compile;

import io.descoped.dc.api.fetch.FetchRequest;
import io.descoped.dc.api.fetch.Fetched;
import io.descoped.dc.api.fetch.Fetcher;
import io.descoped.dc.api.fetch.FetcherContext;
import io.descoped.dc.api.fetch.FetcherOption;
import io.descoped.dc.api.fetch.FetcherProvider;
import io.descoped.dc.api.model.FeatureVersion;
import io.descoped.dc.api.model.Specification;
import io.descoped.dc.api.model.api.Fetch;
import io.descoped.dc.api.plan.AuthCodes;
import io.descoped.dc.api.plan.Diagnostic;
import io.descoped.dc.api.plan.ModelChecks;
import io.descoped.dc.api.plan.StepAddress;
import io.descoped.dc.core.TextModels;
import io.descoped.dc.core.executor.DryRun;
import io.descoped.dc.core.executor.DryRunRefusedException;
import io.descoped.dc.core.executor.SpecificationCheck;
import io.descoped.dc.core.fetch.FetchCodes;
import io.descoped.dc.core.fetch.FetcherProviders;
import io.descoped.dc.core.journey.JourneyChecks;
import io.descoped.dc.core.journey.JourneyCodes;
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
 * a journey ends at its fetcher; the integration tests check one that passes every step, and run it
 * (JourneyRunTest).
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

    // a person's login of the authorization code grant: its journey has no URL, ends its steps in the browser with
    // one wait for redirect, and has no page, so its steps on the page are calls without arguments
    static final String CODE = """
            specification HELSE "A person's login" {
              uses api 1, journey 1, auth 1, css 1, browser 1
              topic "records"
              source "https://api.helse.example.no"
              auth person oauth {
                issuer "https://helseid.example.no"
                client id "dc"
                client key "helse.key"
                grant authorization code through login
                redirect "https://dc.example.no/callback"
                scope "openid records"
                level "idporten-loa-high"
                bind dpop
                profile fapi 2
              }

              journey login {
                fetch with browser()
                click css '#bankid'
                wait for redirect up to 5m
                call records()
              }

              get records "/records" {
                auth person
                store records
              }
            }
            """;

    @Test
    void aJourneyOfAPersonsLoginHasNoUrlEndsAtTheRedirectAndHasNoPage() {
        assertEquals(List.of(), found(CODE));
        assertEquals(List.of(JourneyCodes.URL + " login url"), found(CODE.replace("journey login {",
                "journey login \"/start\" {")));
        assertEquals(List.of(JourneyCodes.URL + " login null", JourneyCodes.REDIRECT + " login:browserSteps[1] until"),
                found(CODE.replace("through login", "through other")));
        assertEquals(List.of(JourneyCodes.REDIRECT + " login:browserSteps[0] until",
                        JourneyCodes.REDIRECT + " login browserSteps"),
                found(CODE.replace("click css '#bankid'\n    wait for redirect up to 5m",
                        "wait for redirect up to 5m\n    click css '#bankid'")));
        assertEquals(List.of(JourneyCodes.NO_PAGE + " login#0 null"), found(CODE.replace("call records()",
                "call records(at = css 'main')")));
        assertEquals(List.of(JourneyCodes.REDIRECT + " login:browserSteps[3] until"), found(BANK.replace(
                "wait for url \"/oversikt\" up to 2m", "wait for url \"/oversikt\" up to 2m\n    wait for redirect up"
                        + " to 1m")));
    }

    // a redirect URI whose query names a parameter the issuer's answer adds is refused before the run: dc could not
    // tell the client's own from the answer's, and the browser would never be seen to come back
    @Test
    void aRedirectUriWhoseQueryNamesAPartOfTheAnswerIsRefused() {
        assertEquals(List.of(), auth(CODE));
        assertEquals(List.of(), auth(CODE.replace("/callback\"", "/callback?client=dc\"")));
        for (String name : List.of("state", "code", "iss", "error", "st%61te")) {
            assertEquals(List.of(AuthCodes.REDIRECT_QUERY + " redirect"), auth(CODE.replace("/callback\"",
                    "/callback?client=dc&" + name + "=1\"")), name);
        }
        assertEquals(List.of(AuthCodes.NOT_A_REDIRECT + " redirect"), auth(CODE.replace("/callback\"",
                "/callback#state=1\"")));
    }

    private static List<String> auth(String text) {
        return ModelChecks.check(TextModels.read(text)).stream()
                .filter(diagnostic -> diagnostic.code().startsWith("auth."))
                .map(diagnostic -> diagnostic.code() + " " + diagnostic.field())
                .toList();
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
                .map(Diagnostic::code).toList();
        assertEquals(List.of(SpecCodes.UNKNOWN_FEATURE), codes);
        Specification model = TextModels.read(BANK);
        DryRun.SavedResponse page = new DryRun.SavedResponse(200, Map.of(),
                "<html></html>".getBytes(StandardCharsets.UTF_8));
        Map<String, String> none = Map.of();
        DryRunRefusedException refused = assertThrows(DryRunRefusedException.class, () -> DryRun.run(
                model, "login", page, none, none, none));
        assertTrue(refused.getMessage().contains("journey"), refused.getMessage());
    }

    // a journey by requests: the requests to the source, their next values, a wait, and the hand-over to a feed
    static final String JOB = """
            specification JOB "An extract job" {
              uses api 1, journey 1, jq 1
              topic "extract"
              parameter apiKey = secret 'job.key'
              parameter since = 0
              source "https://api.example.no" {
                header x-key = "${apiKey}"
              }

              journey extract {
                post "/jobs?since=${since}" {
                  next jobId = jq '.id'
                }
                get "/jobs/${jobId}" {
                  next parts = jq '.parts'
                  wait for jq '.status' = jq '"done"' every 5s up to 30m
                }
                call batches(jobId = jobId)
              }

              feed batches(jobId) "/jobs/${jobId}/batches/${batch}" {
                start batch = 0
                items jq '.items[]' key jq '.id' {
                  store entry
                }
                next batch = batch + 1
              }
            }
            """;

    // the rules of a browser do not hold: no fetch with, no css, no origin of the operator's; the check of the whole
    // text is clean, with no fetcher installed
    @Test
    void aJourneyByRequestsChecksCleanWithoutABrowser() {
        assertEquals(List.of(), found(JOB));
        assertEquals(List.of(), SpecificationCheck.of(TextModels.read(JOB)).diagnostics());
    }

    // a journey by requests is the start, as one in a browser is
    @Test
    void aJourneyByRequestsIsTheStart() {
        String text = JOB.replace("""
                  journey extract {""", """
                  get first "/first" {
                    store first
                  }

                  journey extract {""");
        assertEquals(List.of(JourneyCodes.NOT_START + " extract null"), found(text));
    }

    // a next reads the answer, never a name that reads a secret, a setting or a call: the values of a journey are kept
    @Test
    void aNextOfAJourneyReadsNoSecret() {
        assertEquals(List.of(JourneyCodes.SECRET + " extract:requests[0]:next[0] query"),
                found(JOB.replace("next jobId = jq '.id'", "next jobId = apiKey")));
    }

    // a wait sends its request again, so it is on a get only: a post sent again would make a job again
    @Test
    void aWaitIsOnAGetOnly() {
        String text = JOB.replace("""
                    next jobId = jq '.id'
                """, """
                    next jobId = jq '.id'
                    wait for jq '.status' = jq '"made"' every 5s up to 1m
                """);
        assertEquals(List.of(JourneyCodes.WAIT_METHOD + " extract:requests[0]:until null"), found(text));
    }

    // a wait between two sendings longer than the longest wait would send the request once
    @Test
    void aWaitSendsAgainWithinItsBound() {
        assertEquals(List.of(JourneyCodes.WAIT_EVERY + " extract:requests[1]:until every"),
                found(JOB.replace("every 5s up to 30m", "every 10m up to 5m")));
        assertEquals(List.of(), found(JOB.replace("every 5s up to 30m", "every 5m up to 5m")));
    }

    // a request sees the values of the requests before it, and the hand-over sees them all; a request does not see
    // the next values of its own or of those after it
    @Test
    void aRequestSeesTheValuesBeforeIt() {
        List<String> codes = SpecificationCheck.of(TextModels.read(JOB.replace("post \"/jobs?since=${since}\"",
                "post \"/jobs?since=${parts}\""))).diagnostics().stream().map(Diagnostic::code).toList();
        assertEquals(List.of(VariableCodes.UNSET), codes);
    }

    // a dry run refuses a journey by requests too: each request reads the one before
    @Test
    void aDryRunRefusesAJourneyByRequests() {
        Specification model = TextModels.read(JOB);
        DryRun.SavedResponse page = new DryRun.SavedResponse(200, Map.of(), "{}".getBytes(StandardCharsets.UTF_8));
        Map<String, String> none = Map.of();
        DryRunRefusedException refused = assertThrows(DryRunRefusedException.class, () -> DryRun.run(
                model, "extract", page, none, none, none));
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
