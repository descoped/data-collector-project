package io.descoped.dc.dsl.model;

import io.descoped.dc.api.model.Specification;
import io.descoped.dc.api.model.Template;
import io.descoped.dc.api.model.api.Cost;
import io.descoped.dc.api.model.api.HeaderRead;
import io.descoped.dc.api.model.api.LanguageQuery;
import io.descoped.dc.api.model.api.Limits;
import io.descoped.dc.api.model.api.LimitsFor;
import io.descoped.dc.api.model.api.Rate;
import io.descoped.dc.api.model.api.Source;
import io.descoped.dc.api.model.api.UnitBudget;
import io.descoped.dc.api.plan.Diagnostic;
import io.descoped.dc.api.plan.ModelCheckCodes;
import io.descoped.dc.api.plan.ModelChecks;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The limits of a source as a text writes them: every word of a {@code limits} block and of a {@code limits for}
 * block is read into the model, the model prints back to the same text and reads back as itself, and the checks of
 * the model ({@code limits.*}) find what does not fit together, each at the place of its block in the text.
 */
class LimitsTextTest {

    private static final String FILE = "limits.dc";
    private static final String EVERY_WORD = """
            specification S "s" {
              uses api 1
              topic "t"
              source "https://www.example.no" {
                header accept = "text/html"
                limits {
                  at most 2 at once
                  at most 1 per second
                  start with 1 at once
                  busy when status 420
                  blocked when status 451
                  blocked when status 403
                  blocked when body under 2 KB
                }
                limits for "https://files.example.no" {
                  at most 1 at once
                  at most 30 per minute
                }
              }

              get page "/books" {
                call file()
              }

              get file "https://files.example.no/books" {
              }
            }
            """;

    // a text with the source's limits block as given, and requests to the source and to files.example.no
    private static String source(String blocks) {
        return """
                specification S "s" {
                  uses api 1
                  topic "t"

                  source "https://www.example.no" {
                %s
                  }

                  get page "/books" {
                    call file()
                  }

                  get file "https://files.example.no/books" {
                  }
                }
                """.formatted(blocks.indent(4).stripTrailing());
    }

    private static Specification read(String text) {
        ReadResult result = SpecificationReader.read(FILE, text);
        assertEquals(List.of(), result.diagnostics(), () -> Printed.diagnostics(result.diagnostics()));
        return result.specification();
    }

    // the codes and places of the checks of a text's model
    private static List<String> checks(String text) {
        ReadResult result = SpecificationReader.read(FILE, text);
        assertEquals(List.of(), result.diagnostics(), () -> Printed.diagnostics(result.diagnostics()));
        return ModelChecks.check(result.specification()).stream()
                .map(diagnostic -> diagnostic.code() + " " + diagnostic.field() + " " + place(result, diagnostic))
                .toList();
    }

    private static String place(ReadResult result, Diagnostic diagnostic) {
        SourceMap map = result.sourceMap();
        String field = diagnostic.field();
        if (field.equals("source.limits") || field.startsWith("source.limits.")) {
            return map.limits().map(found -> found.line() + ":" + found.column()).orElse("-");
        }
        int index = Integer.parseInt(field.substring(field.indexOf('[') + 1, field.indexOf(']')));
        return map.limitsFor(index).map(found -> found.line() + ":" + found.column()).orElse("-");
    }

    @Test
    void everyWordIsReadIntoTheModel() {
        Source source = read(EVERY_WORD).source();
        assertEquals(new Limits(2, new Rate(1, ChronoUnit.SECONDS), 1, List.of(420), List.of(451, 403), 2, List.of(),
                List.of()),
                source.limits());
        assertEquals(List.of(new LimitsFor(new Template("https://files.example.no"),
                new Limits(1, new Rate(30, ChronoUnit.MINUTES), null, List.of(), List.of(), null, List.of(),
                        List.of()))),
                source.limitsFor());
        assertEquals(List.of(), ModelChecks.check(read(EVERY_WORD)), "the text's limits fit together");
    }

    @Test
    void theModelPrintsAsTheTextAndReadsBackAsItself() {
        Specification model = read(EVERY_WORD);
        String printed = Printed.text(model, "every word");
        assertEquals(EVERY_WORD, printed);
        Printed.assertReadsBack(model, printed, "every word");
    }

    @Test
    void anEmptyBlockAndAnEmptySourceReadBackAsThemselves() {
        Specification model = read(source("limits {\n}"));
        assertTrue(model.source().limits().isEmpty());
        Printed.assertReadsBack(model, Printed.text(model, "empty"), "empty");
    }

    @Test
    void aStartAboveTheCapIsRefused() {
        assertEquals(List.of(ModelCheckCodes.LIMITS_START_ABOVE_CAP + " source.limits 6:5"), checks(source("""
                limits {
                  at most 2 at once
                  start with 3 at once
                }""")));
        assertEquals(List.of(), checks(source("""
                limits {
                  at most 2 at once
                  start with 2 at once
                }""")), "a start at the cap");
        assertEquals(List.of(), checks(source("""
                limits {
                  start with 8 at once
                }""")), "a start without a cap");
    }

    @Test
    void oneStatusBusyAndBlockedIsRefused() {
        assertEquals(List.of(ModelCheckCodes.LIMITS_BUSY_AND_BLOCKED + " source.limits 6:5"), checks(source("""
                limits {
                  busy when status 420
                  blocked when status 420
                }""")));
    }

    @Test
    void aStatusOfSuccessIsNeitherBusyNorBlocked() {
        assertEquals(List.of(ModelCheckCodes.LIMITS_SUCCESS_STATUS + " source.limits 6:5",
                ModelCheckCodes.LIMITS_SUCCESS_STATUS + " source.limits 6:5"), checks(source("""
                limits {
                  busy when status 204
                  blocked when status 302
                  blocked when status 451
                }""")));
    }

    @Test
    void theStatusesDcReadsItselfAreRefusedInEitherLine() {
        assertEquals(List.of(ModelCheckCodes.LIMITS_RESERVED_STATUS + " source.limits 6:5",
                ModelCheckCodes.LIMITS_RESERVED_STATUS + " source.limits 6:5",
                ModelCheckCodes.LIMITS_RESERVED_STATUS + " source.limits 6:5"), checks(source("""
                limits {
                  busy when status 401
                  busy when status 404
                  blocked when status 410
                }""")));
        assertEquals(List.of(ModelCheckCodes.LIMITS_RESERVED_STATUS + " source.limits 6:5",
                ModelCheckCodes.LIMITS_RESERVED_STATUS + " source.limits 6:5"), checks(source("""
                limits {
                  blocked when status 401
                  blocked when status 404
                }""")));
        assertEquals(List.of(), checks(source("""
                limits {
                  busy when status 420
                  blocked when status 403
                  blocked when status 451
                }""")), "403, 420 and 451 are the text's to say");
    }

    @Test
    void theBusyStatusesDcReadsAlreadyAreRefusedAsBusyAndTakenAsBlocked() {
        assertEquals(List.of(ModelCheckCodes.LIMITS_BUILT_IN_BUSY + " source.limits 6:5",
                ModelCheckCodes.LIMITS_BUILT_IN_BUSY + " source.limits 6:5"), checks(source("""
                limits {
                  busy when status 429
                  busy when status 503
                }""")));
        assertEquals(List.of(), checks(source("""
                limits {
                  blocked when status 429
                }""")), "a source may block with a 429");
    }

    @Test
    void aLimitsForThatIsNoOriginIsRefused() {
        assertEquals(List.of(ModelCheckCodes.LIMITS_NOT_AN_ORIGIN + " source.limitsFor[0] 6:5"), checks(source("""
                limits for "https://files.example.no/books" {
                  at most 1 at once
                }""")));
        assertEquals(List.of(ModelCheckCodes.LIMITS_NOT_AN_ORIGIN + " source.limitsFor[0] 6:5"), checks(source("""
                limits for "files.example.no" {
                  at most 1 at once
                }""")));
    }

    @Test
    void aLimitsForTheSourcesHostIsRefused() {
        assertEquals(List.of(ModelCheckCodes.LIMITS_OWN_HOST + " source.limitsFor[0] 6:5"), checks(source("""
                limits for "http://www.example.no:8080" {
                  at most 1 at once
                }""")));
    }

    @Test
    void twoLimitsForOneHostAreRefused() {
        assertEquals(List.of(ModelCheckCodes.LIMITS_DUPLICATE_HOST + " source.limitsFor[1] 9:5"), checks(source("""
                limits for "https://files.example.no" {
                  at most 1 at once
                }
                limits for "http://files.example.no" {
                  at most 2 at once
                }""")));
    }

    @Test
    void theBudgetsAndCostsAreReadIntoTheModelAndPrintBack() {
        Specification model = read(source("""
                limits {
                  at most 4 at once
                  budget 1250 per 1m
                  budget 65000 per 1h fixed {
                    left from header "RateLimit" item "default" key "r"
                    renews from header "X-Reset" as epoch seconds
                  }
                  cost 1 plus 1 per item jq '.results[]'
                  cost 0 or header "X-Cost" for post "/graphql"
                  cost 2 or jq '.cost' for "/v1/**"
                }""").replace("uses api 1", "uses api 1, jq 1"));
        Limits limits = model.source().limits();
        assertEquals(List.of(new UnitBudget(1250, Duration.ofMinutes(1), false, null, null),
                new UnitBudget(65000, Duration.ofHours(1), true, new HeaderRead("RateLimit", "default", "r"),
                        new UnitBudget.Renews(HeaderRead.of("X-Reset"), UnitBudget.Renews.Form.EPOCH_SECONDS))),
                limits.budgets());
        assertEquals(List.of(new Cost(1, new Cost.PerItem(1, new LanguageQuery("jq", ".results[]", null, Map.of())),
                        null, null),
                new Cost(0, new Cost.Told(new Cost.HeaderNumber("X-Cost")), "post", "/graphql"),
                new Cost(2, new Cost.Told(new Cost.BodyNumber(new LanguageQuery("jq", ".cost", null, Map.of()))),
                        null, "/v1/**")), limits.costs());
        Printed.assertReadsBack(model, Printed.text(model, "budgets"), "budgets");
        assertEquals(List.of(), ModelChecks.check(model));
    }

    @Test
    void aBudgetsWindowIsWholeMinutesWithinADayAndAFixedOneDividesADay() {
        assertEquals(List.of(ModelCheckCodes.LIMITS_BUDGET_WINDOW + " source.limits.budgets[0] 6:5",
                ModelCheckCodes.LIMITS_BUDGET_WINDOW + " source.limits.budgets[1] 6:5",
                ModelCheckCodes.LIMITS_BUDGET_WINDOW + " source.limits.budgets[2] 6:5",
                ModelCheckCodes.LIMITS_BUDGET_WINDOW + " source.limits.budgets[3] 6:5"), checks(source("""
                limits {
                  budget 10 per 30s
                  budget 10 per 90s
                  budget 10 per 25h
                  budget 10 per 7m fixed
                  budget 10 per 8m
                  budget 10 per 24h fixed
                }""")));
    }

    @Test
    void twoBudgetsOfOneWindowAreRefused() {
        assertEquals(List.of(ModelCheckCodes.LIMITS_DUPLICATE_BUDGET + " source.limits.budgets[1] 6:5"),
                checks(source("""
                        limits {
                          budget 10 per 1h
                          budget 20 per 60m fixed
                        }""")));
    }

    @Test
    void aCostNeedsABudgetAndFitsUnderTheSmallest() {
        assertEquals(List.of(ModelCheckCodes.LIMITS_COST_WITHOUT_BUDGET + " source.limits.costs[0] 6:5"),
                checks(source("""
                        limits {
                          cost 2
                        }""")));
        assertEquals(List.of(ModelCheckCodes.LIMITS_COST_ABOVE_BUDGET + " source.limits.costs[0] 6:5"),
                checks(source("""
                        limits {
                          budget 100 per 1m
                          budget 5 per 1h
                          cost 6
                          cost 5
                        }""")));
    }

    @Test
    void aCostIsForAPath() {
        assertEquals(List.of(ModelCheckCodes.LIMITS_COST_PATH + " source.limits.costs[0] 6:5",
                ModelCheckCodes.LIMITS_COST_PATH + " source.limits.costs[1] 6:5",
                ModelCheckCodes.LIMITS_COST_PATH + " source.limits.costs[2] 6:5"), checks(source("""
                limits {
                  budget 100 per 1m
                  cost 1 for "v1/pages"
                  cost 1 for "/v1/pages?all"
                  cost 1 for "/v1/**/pages"
                  cost 1 for "/v1/*/pages/**"
                }""")));
    }

    @Test
    void noBudgetOrCostReadsAHeaderThatCarriesCredentials() {
        assertEquals(List.of(ModelCheckCodes.LIMITS_SECRET_HEADER + " source.limits.budgets[0] 6:5",
                ModelCheckCodes.LIMITS_SECRET_HEADER + " source.limits.costs[0] 6:5"), checks(source("""
                limits {
                  budget 100 per 1m {
                    left from header "authorization"
                  }
                  cost 1 or header "Set-Cookie"
                }""")));
    }

    // a redirect dc follows may lead to a host the text writes nowhere, such as a CDN: its limits are taken
    @Test
    void aLimitsForAHostOnlyARedirectReachesIsTaken() {
        assertEquals(List.of(), checks(source("""
                limits for "https://cdn.example.no" {
                  at most 1 at once
                }""")));
    }
}
