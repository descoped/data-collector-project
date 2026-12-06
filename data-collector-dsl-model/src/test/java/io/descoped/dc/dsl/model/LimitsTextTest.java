package io.descoped.dc.dsl.model;

import io.descoped.dc.api.model.Limits;
import io.descoped.dc.api.model.LimitsFor;
import io.descoped.dc.api.model.Rate;
import io.descoped.dc.api.model.Source;
import io.descoped.dc.api.model.Specification;
import io.descoped.dc.api.model.Template;
import io.descoped.dc.api.plan.Diagnostic;
import io.descoped.dc.api.plan.ModelCheckCodes;
import io.descoped.dc.api.plan.ModelChecks;
import org.junit.jupiter.api.Test;

import java.time.temporal.ChronoUnit;
import java.util.List;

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
        if (field.equals("source.limits")) {
            return map.limits().map(found -> found.line() + ":" + found.column()).orElse("-");
        }
        int index = Integer.parseInt(field.substring(field.indexOf('[') + 1, field.indexOf(']')));
        return map.limitsFor(index).map(found -> found.line() + ":" + found.column()).orElse("-");
    }

    @Test
    void everyWordIsReadIntoTheModel() {
        Source source = read(EVERY_WORD).source();
        assertEquals(new Limits(2, new Rate(1, ChronoUnit.SECONDS), 1, List.of(420), List.of(451, 403), 2),
                source.limits());
        assertEquals(List.of(new LimitsFor(new Template("https://files.example.no"),
                new Limits(1, new Rate(30, ChronoUnit.MINUTES), null, List.of(), List.of(), null))),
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
    void aLimitsForAnOriginNoRequestReachesIsRefused() {
        assertEquals(List.of(ModelCheckCodes.LIMITS_UNREACHED_ORIGIN + " source.limitsFor[0] 6:5"), checks(source("""
                limits for "https://cdn.example.no" {
                  at most 1 at once
                }""")));
        assertEquals(List.of(), checks(source("""
                limits for "https://files.example.no" {
                  at most 1 at once
                }""")), "the origin of a URL the text writes");
        assertEquals(List.of(), checks(source("""
                limits for "http://files.example.no" {
                  at most 1 at once
                }""")), "the host of a URL the text writes, by another scheme");
        assertEquals(List.of(), checks(source("""
                limits for "https://files.example.no:8443" {
                  at most 1 at once
                }""")), "the host of a URL the text writes, by another port");
    }

    @Test
    void anOriginReachedOnlyAsTheRunFillsItIsNotDecided() {
        String text = """
                specification S "s" {
                  uses api 1
                  topic "t"
                  parameter files = "https://files.example.no"

                  source "https://www.example.no" {
                    limits for "https://cdn.example.no" {
                      at most 1 at once
                    }
                  }

                  get page "${files}/books" {
                  }
                }
                """;
        assertEquals(List.of(), checks(text), "a URL whose origin reads a value may go anywhere");
    }

    @Test
    void theOriginOfALoginIsReached() {
        String text = """
                specification S "s" {
                  uses api 1, auth 1, jq 1
                  topic "t"

                  source "https://www.example.no" {
                    limits for "https://login.example.no" {
                      at most 1 at once
                    }
                  }

                  auth api {
                    post "https://login.example.no/token" {
                      body form "grant_type=client_credentials"
                      next token = jq '.access_token'
                    }
                    header Authorization = "Bearer ${token}"
                  }

                  get page "/books" {
                    auth api
                  }
                }
                """;
        assertEquals(List.of(), checks(text));
    }
}
