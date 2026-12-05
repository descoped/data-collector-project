package io.descoped.dc.core.compile;

import io.descoped.dc.api.plan.Diagnostic;
import io.descoped.dc.api.plan.StepAddress;
import io.descoped.dc.core.TextModels;
import io.descoped.dc.core.executor.SpecificationCheck;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The check of the variables a run reads ({@link VariableCodes}): one test per place a variable is read, from the
 * text of a specification, with the address and the field of the finding; a read on two call paths, one of which
 * does not set it; and what never is a finding: a read after a {@code process} step, a null-guarded read, a variable
 * given to the worker. A message names the variable and never holds the text it is read by.
 */
class ModelVariablesTest {

    static final String SECRET = "s3cret";
    static final String URL = "url";
    static final StepAddress START = StepAddress.of("start");
    static final StepAddress LOOP = StepAddress.of("loop");

    // a specification of the functions, with the variables' lines before them
    static String specification(String variables, String functions) {
        return """
                specification checked "variables" {
                  topic "checked"
                %s
                %s}
                """.formatted(variables.indent(2), functions.indent(2));
    }

    static List<Diagnostic> check(String text, Set<String> given) {
        return SpecificationCheck.of(TextModels.read(text), given).diagnostics();
    }

    static List<Diagnostic> check(String text) {
        return check(text, Set.of());
    }

    // the one finding of a text: its variable named in the message, which holds no text of the specification
    static Diagnostic only(String text, String variable) {
        List<Diagnostic> diagnostics = check(text);
        assertEquals(1, diagnostics.size(), diagnostics::toString);
        Diagnostic diagnostic = diagnostics.getFirst();
        assertEquals(VariableCodes.UNSET, diagnostic.code());
        assertTrue(diagnostic.isError());
        assertTrue(diagnostic.message().contains(variable), diagnostic.message());
        assertFalse(diagnostic.message().contains(SECRET), diagnostic.message());
        return diagnostic;
    }

    static void assertAt(StepAddress address, String field, Diagnostic diagnostic) {
        assertEquals(address, diagnostic.address(), diagnostic::toString);
        assertEquals(field, diagnostic.field(), diagnostic::toString);
    }

    @Test
    void anExpressionInAUrl() {
        assertAt(START, URL, only(specification("", """
                get start "https://source.test/%s/${missing}" {
                }
                """.formatted(SECRET)), "missing"));
    }

    @Test
    void anExpressionInAHeader() {
        assertAt(START.part("headers").key("Accept").index(0), null, only(specification("", """
                get start "https://source.test/" {
                  header Accept = "%s ${missing}"
                }
                """.formatted(SECRET)), "missing"));
    }

    @Test
    void anExpressionInABody() {
        assertAt(START.part("body"), "value", only(specification("", """
                post start "https://source.test/" {
                  body text "a=%s&b=${missing}"
                }
                """.formatted(SECRET)), "missing"));
    }

    @Test
    void anExpressionInTheKeyOfAStore() {
        assertAt(START.step("steps", 0).step("steps", 0), "key", only(specification("", """
                get start "https://source.test/" {
                  items jq '.items[]' key jq '.id' {
                    store "%s-${missing}"
                  }
                }
                """.formatted(SECRET)), "missing"));
    }

    @Test
    void anExpressionInTheStateOfAStore() {
        assertAt(START.step("steps", 0).step("steps", 0).part("state").key("kind"), null,
                only(specification("", """
                        get start "https://source.test/" {
                          items jq '.items[]' key jq '.id' {
                            store entry with {
                              kind = "${missing}"
                            }
                          }
                        }
                        """), "missing"));
    }

    @Test
    void aBindingOfAQuery() {
        assertAt(START.step("steps", 0).part("split"), "bindings", only(specification("", """
                get start "https://source.test/" {
                  items jq '.items[] | select(.a == $m)' with { m = missing } key jq '.id' {
                    store entry
                  }
                }
                """), "missing"));
    }

    @Test
    void anExpressionOfAQuery() {
        assertAt(START.step("steps", 0).part("arguments").key("id"), "expression", only(specification("", """
                get start "https://source.test/" {
                  call doc(id = jq '.id' as id | ${id + missing})
                }

                get doc "https://source.test/${id}" {
                }
                """), "missing"));
    }

    @Test
    void aRequireName() {
        assertAt(START.step("steps", 0), "require", only(specification("", """
                get start "https://source.test/" {
                  call doc() require missing
                }

                get doc "https://source.test/doc" {
                }
                """), "missing"));
    }

    // what the engine pinned as the text ${never}: a start that reads a variable no path sets
    @Test
    void theStartOfAFeed() {
        assertAt(LOOP.part("start"), "value", only(specification("", """
                feed loop "https://source.test/items?page=${fromPage}" {
                  start fromPage = ${never}
                  items jq '.items[]' key jq '.id' {
                    store item
                  }
                  next fromPage = jq '.next'
                }
                """), "never"));
    }

    // a start that is a request reads the feed's variables, not its paging value
    @Test
    void theStartOfAFeedThatIsARequest() {
        assertAt(LOOP.part("start"), URL, only(specification("", """
                feed loop "https://source.test/items?page=${fromPage}" {
                  start fromPage = get "https://source.test/first/${fromPage}" jq '.first'
                  next fromPage = jq '.next'
                }
                """), "fromPage"));
    }

    // a feed whose URL does not read its paging value would ask for the same page again and again
    @Test
    void aFeedWhoseUrlDoesNotReadItsPagingValue() {
        List<Diagnostic> diagnostics = check(specification("", """
                feed loop "https://source.test/items" {
                  start fromPage = 0
                  next fromPage = jq '.next'
                }
                """));
        assertEquals(1, diagnostics.size(), diagnostics::toString);
        assertEquals(VariableCodes.PAGING_UNREAD, diagnostics.getFirst().code());
        assertAt(LOOP, URL, diagnostics.getFirst());
        assertTrue(diagnostics.getFirst().message().contains("fromPage"), diagnostics.getFirst().message());
    }

    // a next and a stop read the page: a name no page has, and no path sets, is a finding
    @Test
    void aNextThatReadsAValueNoPageHas() {
        assertAt(LOOP.part("next").part("query"), "expression", only(paged("${other}", ""), "other"));
    }

    @Test
    void aStopThatReadsAValueNoPageHas() {
        assertAt(LOOP.part("stop").part("right"), "expression", only(paged("jq '.next'",
                "stop when jq '.page' >= ${pages}"), "pages"));
    }

    // what a page has: its paging value, the feed's variables, and its document
    @Test
    void aNextAndAStopOfThePagePass() {
        assertEquals(List.of(), check(paged("jq '.next' as next | ${cast.toLong(next) + pageSize}",
                "stop when ${fromPage} >= jq '.pages'")));
    }

    // a feed as the start function, its next and its stop as the blanks say
    static String paged(String next, String stop) {
        return specification("var pageSize = 10", """
                feed loop "https://source.test/items?page=${fromPage}&size=${pageSize}" {
                  start fromPage = 0
                  items jq '.items[]' key jq '.id' {
                    store item
                  }
                  next fromPage = %s
                  %s
                }
                """.formatted(next, stop));
    }

    // a feed that is the start function has no caller to give it a variable: what its URL reads is not set
    @Test
    void aVariableOfAFeedNoCallerGives() {
        assertAt(LOOP, URL, only(specification("var nextPage = \"0\"", """
                feed loop "https://source.test/items?page=${fromPage}&x=${x}" {
                  start fromPage = ${nextPage}
                  items jq '.items[]' key jq '.id' {
                    store item
                  }
                  next fromPage = jq '.next'
                }
                """), "x"));
    }

    // the same feed called with the variable: every page reads it
    @Test
    void aVariableOfAFeedItsCallerGivesIsSet() {
        assertEquals(List.of(), check(specification("var nextPage = \"0\"", """
                get start "https://source.test/start" {
                  call loop(x = jq '.x')
                }

                feed loop "https://source.test/items?page=${fromPage}&x=${x}" {
                  start fromPage = ${nextPage}
                  items jq '.items[]' key jq '.id' {
                    store item
                  }
                  next fromPage = jq '.next'
                }
                """)));
    }

    // a function reached by two call paths, one of which does not set the variable: the finding has that path
    @Test
    void aReadOnTwoPathsOneOfWhichDoesNotSetIt() {
        assertAt(START.step("steps", 1).function("doc"), URL, only(specification("", """
                get start "https://source.test/" {
                  items jq '.items[]' key jq '.id' {
                    call doc(id = jq '.id')
                  }
                  call doc()
                }

                get doc "https://source.test/doc/${id}" {
                }
                """), "id"));
    }

    // a function reached by one call path has its finding at its own address, where the text is
    @Test
    void aReadOnOnePathIsInItsFunction() {
        assertAt(StepAddress.of("doc"), URL, only(specification("", """
                get start "https://source.test/" {
                  items jq '.items[]' key jq '.id' {
                    call doc()
                  }
                }

                get doc "https://source.test/doc/${id}" {
                }
                """), "id"));
    }

    // an item sees its position, its own variables and the paging value of its page
    @Test
    void anItemSeesItsPositionItsVariablesAndThePagingValue() {
        assertEquals(List.of(), check(specification("", """
                feed loop "https://source.test/items?page=${from}" {
                  start from = 0
                  items jq '.items[]' key jq '.id' {
                    var name = jq '.name'
                    store "${position}-${name}-${from}"
                  }
                  next from = jq '.next'
                }
                """)));
    }

    // a process step can set anything: no read after it on its path is a finding, also no require and no binding
    @Test
    void nothingAfterAProcessStepIsAFinding() {
        assertEquals(List.of(), check(specification("", """
                get start "https://source.test/" {
                  process "made"
                  call doc(id = jq '.items[] | select(.a == $m)' with { m = fromProcess }) require alsoFromProcess
                }

                get doc "https://source.test/doc/${id}/${anything}" {
                }
                """)));
    }

    // a process step sets the variables of the later steps of its function only: the steps before it are found
    @Test
    void aReadBeforeAProcessStepIsAFinding() {
        assertAt(START.step("steps", 0), "require", only(specification("", """
                get start "https://source.test/" {
                  call doc() require missing
                  process "made"
                }

                get doc "https://source.test/doc" {
                }
                """), "missing"));
    }

    @Test
    void aHeaderOfTheSpecificationIsReadAtEveryRequest() {
        Diagnostic diagnostic = only(specification("header Authorization = \"Bearer ${token}\"", """
                get start "https://source.test/" {
                }
                """), "token");
        assertNull(diagnostic.address());
        assertEquals("headers[Authorization]", diagnostic.field());
    }

    // a variable of the specification reads the run's variables: one written after it is its text, so it is set
    @Test
    void aVariableOfTheSpecification() {
        Diagnostic diagnostic = only(specification("""
                var later = "1"
                var first = ${later + nowhere}
                """, """
                get start "https://source.test/${first}" {
                }
                """), "nowhere");
        assertNull(diagnostic.address());
        assertEquals("variables[first]", diagnostic.field());
        assertTrue(check(specification("""
                var early = ${late}
                var late = "1"
                """, """
                get start "https://source.test/${early}" {
                }
                """)).isEmpty());
    }

    // a variable given to the worker is set, and a variable of the specification it replaces is not evaluated
    @Test
    void aVariableGivenToTheWorkerIsSet() {
        String text = specification("var replaced = ${nowhere}", """
                get start "https://source.test/${given}/${replaced}" {
                }
                """);
        assertEquals(List.of(VariableCodes.UNSET, VariableCodes.UNSET), check(text).stream().map(Diagnostic::code).toList());
        assertEquals(List.of(), check(text, Set.of("given", "replaced")));
    }

    // a null-guarded read: what the engine evaluates without failing is not a finding, what it fails on is
    @Test
    void aNullGuardedRead() {
        assertEquals(List.of(), check(specification("", """
                get start "https://source.test/${missing ?? 'none'}/${other ? 1 : 2}" {
                }
                """)));
        assertAt(START, URL, only(specification("", """
                get start "https://source.test/${empty(missing) ? 'none' : missing}" {
                }
                """), "missing"));
        assertAt(START, URL, only(specification("", """
                get start "https://source.test/${missing == null ? 'none' : missing}" {
                }
                """), "missing"));
    }

    // ENV and the functions are bound, not variables
    @Test
    void theBoundNamesAreNotVariables() {
        assertEquals(List.of(), check(specification("""
                var start = ${cast.toLong('0') + 1}
                """, """
                get start "https://source.test/${ENV.'a.b'}/${convert.utcDateToEpoc('2020-01-01T00:00:00Z')}/${start}" {
                }
                """)));
    }

    // a signed body: the grant is set under its name for the body, and the identity reads the request's variables
    @Test
    void aSignedBody() {
        String text = specification("""
                var clientId = "client"
                identity grant jwt {
                  bundle   "bundle"
                  issuer   ${clientId}
                  audience "https://audience.test/"
                  scope    "scope"
                  ttl      ${ttl}
                }
                """, """
                post start "https://source.test/token" {
                  body form sign grant as JWT "assertion=${JWT}"
                }
                """);
        assertAt(START.part("body").part("sign"), "timeToLive", only(text, "ttl"));
    }

    // a login sees the run's variables and the next values of its requests before it; never a variable of the
    // request that uses it, nor a next value of a later request of its own
    static final StepAddress LOGIN = StepAddress.login("api");

    static String login(String login) {
        return specification("var clientId = \"client\"\n" + login, """
                get start "https://source.test/list" {
                  items jq '.items[]' key jq '.id' {
                    call detail(id = jq '.id')
                  }
                }

                get detail "https://source.test/detail/${id}" {
                  auth api
                }
                """);
    }

    @Test
    void aLoginSeesTheRunsVariablesAndItsNextValues() {
        assertEquals(List.of(), check(login("""
                auth api {
                  post "https://source.test/token/${clientId}" {
                    next grant = jq '.grant'
                    expires after jq '.ttl' seconds
                  }
                  get "https://source.test/exchange/${grant}" {
                    header X-Client = "${clientId}"
                    next token = body
                  }
                  header Authorization = "Bearer ${token} ${grant}"
                }
                """)));
    }

    @Test
    void aLoginDoesNotSeeAVariableOfTheRequestThatUsesIt() {
        Diagnostic finding = only(login("""
                auth api {
                  post "https://source.test/token/%s/${id}" {
                    next token = jq '.token'
                  }
                  header Authorization = "Bearer ${token}"
                }
                """.formatted(SECRET)), "id");
        assertAt(LOGIN.part("requests").index(0), URL, finding);
        assertTrue(finding.message().contains("a login sees only the run's variables"), finding.message());
    }

    @Test
    void aRequestOfALoginDoesNotSeeTheNextValuesOfALaterOne() {
        assertAt(LOGIN.part("requests").index(0).part("headers").key("X-Later").index(0), null, only(login("""
                auth api {
                  post "https://source.test/token" {
                    header X-Later = "%s ${token}"
                    next grant = jq '.grant'
                  }
                  get "https://source.test/exchange/${grant}" {
                    next token = body
                  }
                  header Authorization = "Bearer ${token}"
                }
                """.formatted(SECRET)), "token"));
    }

    @Test
    void theHeadersOfALoginReadOnlyItsValuesAndTheRunsVariables() {
        assertAt(LOGIN.part("headers").key("Authorization").index(0), null, only(login("""
                auth api {
                  post "https://source.test/token" {
                    next token = jq '.token'
                  }
                  header Authorization = "%s ${token} ${id}"
                }
                """.formatted(SECRET)), "id"));
    }
}
