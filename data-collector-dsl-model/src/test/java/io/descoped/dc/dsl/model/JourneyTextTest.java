package io.descoped.dc.dsl.model;

import io.descoped.dc.api.model.FeatureVersion;
import io.descoped.dc.api.model.Secret;
import io.descoped.dc.api.model.Specification;
import io.descoped.dc.api.model.SpecificationDump;
import io.descoped.dc.api.model.Template;
import io.descoped.dc.api.model.api.Fetch;
import io.descoped.dc.api.model.api.Items;
import io.descoped.dc.api.model.api.LanguageQuery;
import io.descoped.dc.api.model.auth.JourneyLogin;
import io.descoped.dc.api.model.journey.Click;
import io.descoped.dc.api.model.journey.GoTo;
import io.descoped.dc.api.model.journey.Journey;
import io.descoped.dc.api.model.journey.SelectOption;
import io.descoped.dc.api.model.journey.TypeSecret;
import io.descoped.dc.api.model.journey.WaitFor;
import io.descoped.dc.api.plan.AuthCodes;
import io.descoped.dc.api.plan.Diagnostic;
import io.descoped.dc.api.plan.ModelCheckCodes;
import io.descoped.dc.api.plan.ModelChecks;
import io.descoped.dc.api.plan.StepAddress;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A journey and a login from a journey as a text writes them: every line is read into the model with its place, the
 * model prints back to the same text and reads back as itself, and what the model cannot hold is reported.
 */
class JourneyTextTest {

    private static final String BANK = """
            specification BANK "A bank's accounts" {
              uses api 1, journey 1, auth 1, css 1, browser 1
              topic "bank-accounts"
              source "https://bank.example.no"
              auth bank from login {
                for "https://api.bank.example.no"
              }

              journey login "/logg-inn" {
                fetch with browser(engine = 'chromium')
                go to "/logg-inn/bankid"
                type css '#ssn' from secret 'bank.ssn'
                select css '#language' option "nb"
                click css 'button[type=submit]'
                wait for url "/oversikt" up to 2m
                wait for text "Velkommen" up to 30s
                wait for css '.accounts' up to 10s
                items css '.account' key css '.number' {
                  store account
                }
              }
            }
            """;

    private static final LanguageQuery ACCOUNTS = css(".accounts");

    private static ReadResult read(String text) {
        return Texts.valid(text);
    }

    @Test
    void everyLineIsReadIntoTheModel() {
        Specification model = read(BANK).specification();
        Journey journey = (Journey) model.functions().get("login");
        assertEquals("login", model.start());
        assertEquals(new Template("/logg-inn"), journey.url());
        assertEquals(new Fetch("browser", Map.of("engine", new Template("chromium"))), journey.fetch());
        assertEquals(List.of(
                new GoTo(new Template("/logg-inn/bankid")),
                new TypeSecret(css("#ssn"), new Secret("bank.ssn")),
                new SelectOption(css("#language"), new Template("nb")),
                new Click(css("button[type=submit]")),
                new WaitFor(new WaitFor.Url(new Template("/oversikt")), Duration.ofMinutes(2)),
                new WaitFor(new WaitFor.Text(new Template("Velkommen")), Duration.ofSeconds(30)),
                new WaitFor(new WaitFor.Element(ACCOUNTS), Duration.ofSeconds(10))), journey.browserSteps());
        assertEquals(1, journey.steps().size());
        assertTrue(journey.steps().getFirst() instanceof Items);
        assertEquals(List.of(new JourneyLogin("bank", "login", List.of(new Template("https://api.bank.example.no")))),
                model.logins());
        assertEquals(List.of(), ModelChecks.check(model), "the journey fits the model's checks");
    }

    @Test
    void theModelPrintsAsTheTextAndReadsBackAsItself() {
        Specification model = read(BANK).specification();
        PrintResult printed = SpecificationPrinter.print(model);
        assertEquals(List.of(), printed.diagnostics());
        assertEquals(BANK, printed.text());
        assertEquals(SpecificationDump.dump(model), SpecificationDump.dump(read(printed.text()).specification()));
    }

    // a login from a journey without origins is one line, and prints as one
    @Test
    void aLoginFromAJourneyWithoutOriginsIsOneLine() {
        String text = BANK.replace("""
                  auth bank from login {
                    for "https://api.bank.example.no"
                  }
                """, """
                  auth bank from login
                """);
        Specification model = read(text).specification();
        assertEquals(List.of(new JourneyLogin("bank", "login", List.of())), model.logins());
        PrintResult printed = SpecificationPrinter.print(model);
        assertEquals(List.of(), printed.diagnostics());
        assertEquals(text, printed.text());
    }

    @Test
    void everyPartHasItsPlace() {
        ReadResult result = read(BANK);
        SourceMap map = result.sourceMap();
        StepAddress login = StepAddress.of("login");
        StepAddress steps = login.part("browserSteps");
        assertEquals("journey login \"/logg-inn\" {", firstLine(at(BANK, map.find(login))));
        assertEquals("\"/logg-inn\"", at(BANK, map.find(login.part("url"))));
        assertEquals("fetch with browser(engine = 'chromium')", at(BANK, map.find(login.part("fetch"))));
        assertEquals("go to \"/logg-inn/bankid\"", at(BANK, map.find(steps.index(0))));
        assertEquals("\"/logg-inn/bankid\"", at(BANK, map.find(steps.index(0).part("url"))));
        assertEquals("css '#ssn'", at(BANK, map.find(steps.index(1).part("target"))));
        assertEquals("secret 'bank.ssn'", at(BANK, map.find(steps.index(1).part("secret"))));
        assertEquals("\"nb\"", at(BANK, map.find(steps.index(2).part("option"))));
        assertEquals("click css 'button[type=submit]'", at(BANK, map.find(steps.index(3))));
        assertEquals("\"/oversikt\"", at(BANK, map.find(steps.index(4).part("until"))));
        assertEquals("2m", at(BANK, map.find(steps.index(4).part("upTo"))));
        assertEquals("\"Velkommen\"", at(BANK, map.find(steps.index(5).part("until"))));
        assertEquals("css '.accounts'", at(BANK, map.find(steps.index(6).part("until"))));
        assertTrue(at(BANK, map.step("login", 0)).startsWith("items css '.account'"));
        StepAddress bank = StepAddress.login("bank");
        assertTrue(at(BANK, map.find(bank)).startsWith("auth bank from login {"));
        assertEquals("login", at(BANK, map.find(bank.part("journey"))));
        assertEquals("for \"https://api.bank.example.no\"", at(BANK, map.find(bank.part("origins").index(0))));
    }

    @Test
    void aWaitOfZeroOrBelowIsReported() {
        String text = """
                specification S "s" {
                  uses api 1, journey 1, css 1, browser 1
                  topic "t"

                  journey login "https://example.org/" {
                    fetch with browser()
                    wait for css 'main' up to 0s
                    wait for url "https://example.org/a" up to -1m
                  }
                }
                """;
        List<Diagnostic> diagnostics = SpecificationReader.read("t.dc", text).diagnostics();
        assertEquals(List.of(ModelCodes.OUT_OF_RANGE + " 7:31", ModelCodes.OUT_OF_RANGE + " 8:48"),
                diagnostics.stream().map(diagnostic -> diagnostic.code() + " " + diagnostic.origin().line() + ":"
                        + diagnostic.origin().column()).toList());
    }

    // a login from a name that is no journey, and a journey's URLs that start with / without a source
    @Test
    void aLoginFromNoJourneyAndASlashWithoutASourceAreFoundByTheModelsChecks() {
        Specification model = read("""
                specification S "s" {
                  uses api 1, journey 1, auth 1, css 1, browser 1
                  topic "t"
                  auth bank from page

                  journey login "/logg-inn" {
                    fetch with browser()
                    go to "/start"
                    wait for url "/done" up to 1m
                    call page()
                  }

                  get page "https://example.org/page" {
                    items css 'li' key css 'a' {
                      store page
                    }
                  }
                }
                """).specification();
        assertEquals(List.of(AuthCodes.NOT_A_JOURNEY + " auth bank journey",
                        ModelCheckCodes.NO_SOURCE + " login url",
                        ModelCheckCodes.NO_SOURCE + " login:browserSteps[0] url",
                        ModelCheckCodes.NO_SOURCE + " login:browserSteps[1] until"),
                ModelChecks.check(model).stream().map(diagnostic -> diagnostic.code() + " " + diagnostic.address()
                        + " " + diagnostic.field()).sorted().toList());
    }

    @Test
    void aJourneyInAModelPrintsTheFeatureItUses() {
        Journey journey = new Journey("login", new Template("https://example.org/"), new Fetch("browser", Map.of()),
                List.of(new Click(css("a"))), List.of());
        Map<String, FeatureVersion> uses = new LinkedHashMap<>();
        uses.put("api", new FeatureVersion(1, 0));
        Specification model = new Specification("S", "s", uses, new Template("t"), Map.of(), null, List.of(),
                Map.of("login", journey), "login");
        PrintResult printed = SpecificationPrinter.print(model);
        assertEquals(List.of(PrintCodes.NOT_IN_USES + " login", PrintCodes.NOT_IN_USES + " login",
                        PrintCodes.NOT_IN_USES + " login:browserSteps[0]:target"),
                printed.diagnostics().stream().map(diagnostic -> diagnostic.code() + " " + diagnostic.address())
                        .toList());
    }

    private static LanguageQuery css(String selector) {
        return new LanguageQuery("css", selector, null, Map.of());
    }

    private static String at(String text, Optional<SourcePlace> place) {
        assertTrue(place.isPresent());
        return text.substring(place.get().start(), place.get().end());
    }

    private static String firstLine(String text) {
        return text.lines().findFirst().orElseThrow();
    }
}
