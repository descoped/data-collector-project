package io.descoped.dc.core.compile;

import io.descoped.dc.api.plan.Diagnostic;
import io.descoped.dc.api.plan.StepAddress;
import io.descoped.dc.core.TextModels;
import io.descoped.dc.core.executor.SpecificationCheck;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The check of the names a run reads ({@link VariableCodes}): one test per place a name is read, from the text of a
 * specification, with the address and the field of the finding; what a function sees (its parameters, the
 * specification's, its paging value, an item's key and variables, never its caller's); and what never is a finding: a
 * read after a {@code process} step in its function, a null-guarded read, a parameter a task gives. A message names
 * the variable and never holds the text it is read by.
 */
class ModelVariablesTest {

    static final String SECRET = "s3cret";
    static final String URL = "url";
    static final StepAddress START = StepAddress.of("start");
    static final StepAddress LOOP = StepAddress.of("loop");
    static final StepAddress DOC = StepAddress.of("doc");

    // a specification of the functions, with the header lines before them
    static String specification(String headers, String functions) {
        return """
                specification checked "variables" {
                  topic "checked"
                %s
                %s}
                """.formatted(headers.indent(2), functions.indent(2));
    }

    static List<Diagnostic> check(String text, Map<String, String> given) {
        return SpecificationCheck.of(TextModels.read(text), given).diagnostics();
    }

    static List<Diagnostic> check(String text) {
        return check(text, Map.of());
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
    void anExpressionOfAnArgument() {
        assertAt(START.step("steps", 0).part("arguments").key("id"), "expression", only(specification("", """
                get start "https://source.test/" {
                  call doc(id = jq '.id' as id | ${id + missing})
                }

                get doc(id) "https://source.test/${id}" {
                }
                """), "missing"));
    }

    // a name alone as an argument reads the value of that name where the call is
    @Test
    void aNameAloneAsAnArgument() {
        assertAt(START.step("steps", 0).part("arguments").key("id"), null, only(specification("", """
                get start "https://source.test/" {
                  call doc(id)
                }

                get doc(id) "https://source.test/${id}" {
                }
                """), "id"));
    }

    // what the engine pinned as the text ${never}: a start that reads a name the feed does not see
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

    // a start that is a request reads the feed's names, not its paging value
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

    // a next and a stop read the page: a name no page has is a finding
    @Test
    void aNextThatReadsAValueNoPageHas() {
        assertAt(LOOP.part("next").part("query"), "expression", only(paged("${other}", ""), "other"));
    }

    @Test
    void aStopThatReadsAValueNoPageHas() {
        assertAt(LOOP.part("stop").part("right"), "expression", only(paged("jq '.next'",
                "stop when jq '.page' >= ${pages}"), "pages"));
    }

    // what a page has: its paging value, the parameters, and its document
    @Test
    void aNextAndAStopOfThePagePass() {
        assertEquals(List.of(), check(paged("jq '.next' as next | ${cast.toLong(next) + pageSize}",
                "stop when ${fromPage} >= jq '.pages'")));
    }

    // a feed as the start function, its next and its stop as the blanks say
    static String paged(String next, String stop) {
        return specification("parameter pageSize = 10", """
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

    // a feed sees its parameters, which every call gives, on every page and in its start
    @Test
    void aFeedSeesItsParameters() {
        assertEquals(List.of(), check(specification("parameter nextPage = \"0\"", """
                get start "https://source.test/start" {
                  call loop(x = jq '.x')
                }

                feed loop(x) "https://source.test/${x}/items?page=${fromPage}" {
                  start fromPage = get "https://source.test/${x}/first?from=${nextPage}" jq '.first'
                  items jq '.items[]' key jq '.id' {
                    store "${x}-${key}"
                  }
                  next fromPage = jq '.next'
                }
                """)));
    }

    // a function does not see what its caller sees: an item's variable must be given as an argument
    @Test
    void aFunctionDoesNotSeeItsCaller() {
        assertAt(DOC, URL, only(specification("", """
                get start "https://source.test/" {
                  items jq '.items[]' key jq '.id' {
                    var name = jq '.name'
                    call doc(id = jq '.id')
                  }
                }

                get doc(id) "https://source.test/doc/${id}/${name}" {
                }
                """), "name"));
        assertEquals(List.of(), check(specification("", """
                get start "https://source.test/" {
                  items jq '.items[]' key jq '.id' {
                    var name = jq '.name'
                    call doc(id = jq '.id', name)
                  }
                }

                get doc(id, name) "https://source.test/doc/${id}/${name}" {
                }
                """)));
    }

    // a function called from two places is checked once, on its own, at its own address
    @Test
    void aFunctionIsCheckedOnceWhateverCallsIt() {
        assertAt(DOC, URL, only(specification("", """
                get start "https://source.test/" {
                  items jq '.items[]' key jq '.id' {
                    call doc(id = jq '.id')
                  }
                  call doc(id = jq '.first')
                }

                get doc(id) "https://source.test/doc/${id}/${other}" {
                }
                """), "other"));
    }

    // an item sees its key, its own variables and the paging value of its page
    @Test
    void anItemSeesItsKeyItsVariablesAndThePagingValue() {
        assertEquals(List.of(), check(specification("", """
                feed loop "https://source.test/items?page=${from}" {
                  start from = 0
                  items jq '.items[]' key jq '.id' {
                    var name = jq '.name'
                    store "${key}-${name}-${from}"
                  }
                  next from = jq '.next'
                }
                """)));
    }

    // a process step can set anything in its function: no read after it there is a finding, no binding and no name
    // alone either
    @Test
    void nothingAfterAProcessStepInItsFunctionIsAFinding() {
        assertEquals(List.of(), check(specification("", """
                get start "https://source.test/" {
                  process "made"
                  call doc(id = jq '.items[] | select(.a == $m)' with { m = fromProcess }, other = alsoFromProcess)
                }

                get doc(id, other) "https://source.test/doc/${id}/${other}" {
                }
                """)));
    }

    // a process step sets the names of the later steps of its function only: the steps before it are found, and so
    // is the function it calls
    @Test
    void aProcessStepOpensOnlyItsOwnFunction() {
        assertAt(START.step("steps", 0).part("arguments").key("id"), "expression", only(specification("", """
                get start "https://source.test/" {
                  call doc(id = ${missing})
                  process "made"
                }

                get doc(id) "https://source.test/doc/${id}" {
                }
                """), "missing"));
        assertAt(DOC, URL, only(specification("", """
                get start "https://source.test/" {
                  process "made"
                  call doc()
                }

                get doc "https://source.test/doc/${fromProcess}" {
                }
                """), "fromProcess"));
    }

    // the topic, the URL of the source and the source's headers read the parameters; they have no address
    @Test
    void theTopicAndTheSourceReadTheParameters() {
        Diagnostic header = only(specification("""
                source "https://source.test" {
                  header Authorization = "Bearer ${token}"
                }
                """, """
                get start "/" {
                }
                """), "token");
        assertNull(header.address());
        assertEquals("source.headers[Authorization]", header.field());
        Diagnostic url = only(specification("source \"https://${host}\"", """
                get start "/" {
                }
                """), "host");
        assertNull(url.address());
        assertEquals("source.url", url.field());
        Diagnostic topic = only("""
                specification checked "variables" {
                  topic "checked-${event}"

                  get start "https://source.test/" {
                  }
                }
                """, "event");
        assertNull(topic.address());
        assertEquals("topic", topic.field());
        assertEquals(List.of(), check("""
                specification checked "variables" {
                  topic "checked-${event}"
                  parameter event = "utkast"
                  parameter host  = "source.test"
                  source "https://${host}/${event}" {
                    header X-Event = "${event}"
                  }

                  get start "/" {
                  }
                }
                """));
    }

    // the engine fills the source's headers with the specification's parameters only: a header that reads the paging
    // value of the one feed that sends it, which its URL sees, is found, once, with no address
    @Test
    void aSourceHeaderDoesNotSeeAFunctionsNames() {
        Diagnostic header = only(specification("""
                source "https://source.test" {
                  header X-Id = "${id}"
                }
                """, """
                feed loop "/page/${id}" {
                  start id = 1
                  next id = jq '.next'
                }
                """), "id");
        assertNull(header.address());
        assertEquals("source.headers[X-Id]", header.field());
        assertTrue(header.message().contains("the source's header X-Id"), header.message());
    }

    // a default of a parameter reads the parameters written before it
    @Test
    void aParameterOfTheSpecification() {
        Diagnostic diagnostic = only(specification("""
                parameter later = "1"
                parameter first = ${later + nowhere}
                """, """
                get start "https://source.test/${first}" {
                }
                """), "nowhere");
        assertNull(diagnostic.address());
        assertEquals("parameters[first]", diagnostic.field());
        Diagnostic after = only(specification("""
                parameter early = ${late}
                parameter late = "1"
                """, """
                get start "https://source.test/${early}" {
                }
                """), "late");
        assertEquals("parameters[early]", after.field());
    }

    // a parameter a task gives is a value: its default is not read
    @Test
    void aParameterATaskGivesIsNotRead() {
        String text = specification("parameter replaced = ${nowhere}", """
                get start "https://source.test/${replaced}" {
                }
                """);
        assertEquals(List.of(VariableCodes.UNSET), check(text).stream().map(Diagnostic::code).toList());
        assertEquals(List.of(), check(text, Map.of("replaced", "given")));
    }

    // a task gives values only for the parameters of the specification, each read as the type of its default
    @Test
    void aGivenValueIsAParameterOfItsType() {
        String text = specification("""
                parameter pages   = 10
                parameter verbose = false
                parameter name    = "n"
                """, """
                get start "https://source.test/${name}?size=${pages}&verbose=${verbose}" {
                }
                """);
        assertEquals(List.of(), check(text, Map.of("pages", "11", "verbose", "true", "name", "anything")));
        List<Diagnostic> unknown = check(text, Map.of("other", "1"));
        assertEquals(List.of(VariableCodes.UNKNOWN_PARAMETER), unknown.stream().map(Diagnostic::code).toList());
        assertTrue(unknown.getFirst().message().contains("other"), unknown.getFirst().message());
        List<Diagnostic> typed = check(text, Map.of("pages", "ten", "verbose", "yes"));
        assertEquals(List.of(VariableCodes.PARAMETER_TYPE, VariableCodes.PARAMETER_TYPE),
                typed.stream().map(Diagnostic::code).toList());
        typed.forEach(diagnostic -> assertFalse(diagnostic.message().contains("ten")
                || diagnostic.message().contains("yes"), diagnostic.message()));
        assertEquals(Set.of("parameters[pages]", "parameters[verbose]"),
                typed.stream().map(Diagnostic::field).collect(Collectors.toSet()));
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
                parameter start = ${cast.toLong('0') + 1}
                """, """
                get start "https://source.test/${ENV.'a.b'}/${convert.utcDateToEpoc('2020-01-01T00:00:00Z')}/${start}" {
                }
                """)));
    }

    // a signed body: the grant is set under its name for the body, and the identity reads the request's names
    @Test
    void aSignedBody() {
        String text = specification("""
                parameter clientId = "client"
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

    // a login sees the parameters of the specification and the next values of its requests before it; never a name of
    // the request that uses it, nor a next value of a later request of its own
    static final StepAddress LOGIN = StepAddress.login("api");

    static String login(String login) {
        return specification("parameter clientId = \"client\"\n" + login, """
                get start "https://source.test/list" {
                  items jq '.items[]' key jq '.id' {
                    call detail(id = jq '.id')
                  }
                }

                get detail(id) "https://source.test/detail/${id}" {
                  auth api
                }
                """);
    }

    @Test
    void aLoginSeesTheParametersAndItsNextValues() {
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
    void aLoginDoesNotSeeANameOfTheRequestThatUsesIt() {
        Diagnostic finding = only(login("""
                auth api {
                  post "https://source.test/token/%s/${id}" {
                    next token = jq '.token'
                  }
                  header Authorization = "Bearer ${token}"
                }
                """.formatted(SECRET)), "id");
        assertAt(LOGIN.part("requests").index(0), URL, finding);
        assertTrue(finding.message().contains("a login sees the parameters of the specification"),
                finding.message());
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
    void theHeadersOfALoginReadOnlyItsValuesAndTheParameters() {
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
