package io.descoped.dc.dsl.model;

import io.descoped.dc.api.model.Function;
import io.descoped.dc.api.model.Specification;
import io.descoped.dc.api.model.api.Each;
import io.descoped.dc.api.model.api.Feed;
import io.descoped.dc.api.model.api.Items;
import io.descoped.dc.api.model.api.Request;
import io.descoped.dc.api.model.api.Step;
import io.descoped.dc.api.model.connector.Connector;
import io.descoped.dc.api.model.crawl.Crawl;
import io.descoped.dc.api.model.journey.Journey;
import io.descoped.dc.api.plan.Diagnostic;
import io.descoped.dc.api.plan.StepAddress;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestFactory;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The source map: one test for each kind of lookup, each checking the text at the place it gives, and a test over the
 * documents that every function and every step of the model has a place that starts with its word.
 */
class SourceMapTest {

    private static final String FILE = "every-kind.dc";
    private static final String LOOP_ID = "loop";
    private static final String PAGE_ID = "page";
    private static final String STEPS = "steps";
    private static final String MISSING = "missing";
    private static final String GRANT = "grant";
    private static final String DETAIL = "detail";
    private static final String BODY = "body";
    private static final String WHEN = "when";
    private static final String ARGUMENTS = "arguments";
    private static final String SPLIT = "split";
    private static final String KEY = "key";
    private static final String NAME = "name";
    private static final String TEXT_FIELD = "text";
    private static final String INPUT = "input";
    private static final String TEXT = """
            specification S "s" {
              uses api 1, auth 1, jq 1, regex 1
              topic "t"
              parameter baseURL = "https://example.org"
              parameter nextPage = 1
              source "https://example.org" {
                header Accept = "application/json"
                header Accept = "text/xml"
                certificate "certs"
                limits {
                  at most 4 at once
                  at most 600 per minute
                }
                limits for "https://files.example.org" {
                  at most 1 at once
                }
              }

              auth grant oauth {
                issuer "https://login.example.org/"
                client id "me"
                client certificate "keys"
                grant jwt bearer
                scope "read"
                resource "https://example.org/"
                claim tenant = "t"
              }

              auth api {
                post "${baseURL}/token" {
                  body form "a=b"
                  next grantToken = jq '.t'
                  expires after jq '.e' seconds
                }
                get "${baseURL}/exchange" {
                  header Authorization = "Bearer ${grantToken}"
                  next apiToken = body
                }
                header Authorization = "Bearer ${apiToken}"
              }

              feed loop "${baseURL}/items?page=${fromPage}" {
                header X-Feed = "f"
                start fromPage = get "${baseURL}/first" jq '.first'
                call page(token = body, fromPage)
                next fromPage = jq '.next' + 1
                stop when jq '.page' >= jq '.pages'
              }

              post page(token, fromPage) "${baseURL}/items?page=${fromPage}" {
                header Authorization = "Bearer ${token}"
                part a = "x"
                part b file "f" = "y" charset "UTF-8"
                retry while 404 every 15s
                accept 200, 404 when jq '.code' is "A"
                items jq '.items[]' key jq '.id' | regex '[0-9]+' {
                  var name = jq '.name' | regex '[a-z]+'
                  store entry with {
                    name = "${name}"
                  }
                  each jq '.files[]' {
                    call detail(id = jq '$x' with { x = name })
                  }
                }
                process "p" yields q
              }

              get detail(id) "/${id}" {
                auth api
                body text "t"
                store detail
              }
            }
            """;
    private static final SourceMap MAP = SpecificationReader.read(FILE, TEXT).sourceMap();
    private static final StepAddress LOOP = StepAddress.of(LOOP_ID);
    private static final StepAddress PAGE = StepAddress.of(PAGE_ID);
    private static final StepAddress ITEMS = PAGE.step(STEPS, 0);

    // the text at the place, after checking that its line and column are those of its start
    private static String text(Optional<SourcePlace> found) {
        SourcePlace place = found.orElseThrow();
        assertEquals(FILE, place.file());
        int lineStart = TEXT.lastIndexOf('\n', place.start() - 1) + 1;
        assertEquals(TEXT.substring(0, place.start()).chars().filter(c -> c == '\n').count() + 1, place.line());
        assertEquals(place.start() - lineStart + 1, place.column());
        return TEXT.substring(place.start(), place.end());
    }

    private static String find(StepAddress address) {
        return text(MAP.find(address));
    }

    @Test
    void theHeadersOfTheSpecification() {
        ReadResult result = SpecificationReader.read(FILE, TEXT);
        assertEquals(List.of(), result.diagnostics());
        SourceMap map = result.sourceMap();
        assertEquals(FILE, map.file());
        assertTrue(text(map.specification()).startsWith("specification S"));
        assertEquals("topic \"t\"", text(map.topic()));
        assertEquals("uses api 1, auth 1, jq 1, regex 1", text(map.uses()), "the line, for what it lacks");
        assertEquals("jq 1", text(map.use("jq")));
        assertTrue(map.use("xpath").isEmpty());
        assertEquals("certificate \"certs\"", text(map.certificate()));
        assertTrue(text(map.limits()).startsWith("limits {"));
        assertTrue(text(map.limits()).endsWith("at most 600 per minute\n    }"), text(map.limits()));
        assertTrue(text(map.limitsFor(0)).startsWith("limits for \"https://files.example.org\" {"));
        assertTrue(map.limitsFor(1).isEmpty());
        assertEquals("header Accept = \"text/xml\"", text(map.header("Accept", 1)));
        assertTrue(map.header("Accept", 2).isEmpty());
        assertEquals("parameter nextPage = 1", text(map.parameter("nextPage")));
        assertTrue(map.parameter(MISSING).isEmpty());
        assertTrue(text(map.source()).startsWith("source \"https://example.org\" {"));
        assertTrue(text(map.source()).endsWith("}"));
        assertEquals("\"https://example.org\"", text(map.sourceUrl()));
    }

    // a signer, in the source, on a request and on a request of a login, and the origins a login lists, each at its
    // line
    @Test
    void theSignersAndTheOriginsOfALogin() {
        String text = """
                specification S "s" {
                  uses api 1, auth 1, jq 1, hmac 1
                  topic "t"
                  source "https://example.org" {
                    signed by hmac.sha256(keyId = 'k', secret = setting 's')
                  }

                  auth api {
                    post "/token" {
                      signed by hmac.sha256(keyId = 'login', secret = setting 's')
                      next token = jq '.t'
                    }
                    header Authorization = "Bearer ${token}"
                    for "https://files.example.org"
                    for "https://other.example.org:8443"
                  }

                  get page "/items" {
                    auth api
                    signed by hmac.sha256(keyId = 'page', secret = setting 's')
                    store page
                  }
                }
                """;
        ReadResult result = SpecificationReader.read(FILE, text);
        assertEquals(List.of(), result.diagnostics());
        SourceMap map = result.sourceMap();
        java.util.function.Function<Optional<SourcePlace>, String> at = found -> {
            SourcePlace place = found.orElseThrow();
            return text.substring(place.start(), place.end());
        };
        assertEquals("signed by hmac.sha256(keyId = 'k', secret = setting 's')", at.apply(map.signer()));
        assertEquals("secret = setting 's'", at.apply(map.signerArgument("secret")));
        assertEquals("signed by hmac.sha256(keyId = 'page', secret = setting 's')",
                at.apply(map.find(PAGE.part("signer"))));
        assertEquals("keyId = 'page'", at.apply(map.find(PAGE.part("signer").part(ARGUMENTS).key("keyId"))));
        StepAddress login = StepAddress.login("api");
        assertEquals("signed by hmac.sha256(keyId = 'login', secret = setting 's')",
                at.apply(map.find(login.part("requests").index(0).part("signer"))));
        assertEquals("for \"https://other.example.org:8443\"", at.apply(map.find(login.part("origins").index(1))));
    }

    // the fetch with line of a request and of a feed, and each of its options, at its place
    @Test
    void theFetcherOfARequestAndOfAFeed() {
        String text = """
                specification S "s" {
                  uses api 1, jq 1, files 1
                  topic "t"

                  get page "https://example.org/items" {
                    fetch with files(root = 'site', strict)
                    call pages()
                  }

                  feed pages "https://example.org/pages/${p}" {
                    fetch with files(root = 'pages')
                    start p = 1
                    items jq '.items[]' key jq '.id' {
                      store page
                    }
                    next p = jq '.next'
                  }
                }
                """;
        ReadResult result = SpecificationReader.read(FILE, text);
        assertEquals(List.of(), result.diagnostics());
        SourceMap map = result.sourceMap();
        java.util.function.Function<Optional<SourcePlace>, String> at = found -> {
            SourcePlace place = found.orElseThrow();
            return text.substring(place.start(), place.end());
        };
        assertEquals("fetch with files(root = 'site', strict)", at.apply(map.find(PAGE.part("fetch"))));
        assertEquals("root = 'site'", at.apply(map.find(PAGE.part("fetch").part("options").key("root"))));
        assertEquals("strict", at.apply(map.find(PAGE.part("fetch").part("options").key("strict"))));
        assertEquals("fetch with files(root = 'pages')",
                at.apply(map.find(StepAddress.of("pages").part("fetch"))));
    }

    @Test
    void anOAuthLoginAndItsLines() {
        StepAddress grant = StepAddress.login(GRANT);
        assertTrue(text(MAP.login(GRANT)).startsWith("auth grant oauth {"));
        assertEquals("issuer \"https://login.example.org/\"", find(grant.part("issuer")));
        assertEquals("client id \"me\"", find(grant.part("clientId")));
        assertEquals("client certificate \"keys\"", find(grant.part("client")));
        assertEquals("grant jwt bearer", find(grant.part("grant")));
        assertEquals("resource \"https://example.org/\"", find(grant.part("resources").index(0)));
        assertEquals("claim tenant = \"t\"", find(grant.part("claims").key("tenant")));
        assertTrue(MAP.find(grant.part("timeToLive")).isEmpty());
        assertTrue(MAP.find(grant.part("claims").key("other")).isEmpty());
    }

    @Test
    void aLoginItsRequestsAndTheRequestThatUsesIt() {
        StepAddress login = StepAddress.login("api");
        assertTrue(text(MAP.login("api")).startsWith("auth api {"));
        assertTrue(text(MAP.login("api")).endsWith("header Authorization = \"Bearer ${apiToken}\"\n  }"));
        assertEquals(MAP.login("api"), MAP.find(login));
        StepAddress first = login.part("requests").index(0);
        assertTrue(find(first).startsWith("post \"${baseURL}/token\" {"));
        assertEquals("\"${baseURL}/token\"", find(first.part("url")));
        assertEquals("body form \"a=b\"", find(first.part(BODY)));
        assertEquals("next grantToken = jq '.t'", find(first.part("next").index(0)));
        assertEquals("grantToken", find(first.part("next").index(0).part(NAME)));
        assertEquals("jq '.t'", find(first.part("next").index(0).part("query")));
        assertEquals("jq '.e'", find(first.part("expires")));
        StepAddress second = login.part("requests").index(1);
        assertEquals("\"Bearer ${grantToken}\"", find(second.part("headers").key("Authorization").index(0)));
        assertEquals("\"Bearer ${apiToken}\"", find(login.part("headers").key("Authorization").index(0)));
        assertEquals("api", find(StepAddress.of(DETAIL).part("login")));
        assertTrue(MAP.login(MISSING).isEmpty());
    }

    @Test
    void aFunctionAndItsName() {
        assertTrue(text(MAP.function(LOOP_ID)).startsWith("feed loop \"${baseURL}/items?page=${fromPage}\" {"));
        assertTrue(text(MAP.function(DETAIL)).endsWith("store detail\n  }"));
        assertEquals(DETAIL, text(MAP.functionName(DETAIL)));
        assertEquals(MAP.function(PAGE_ID), MAP.find(PAGE));
        assertTrue(MAP.function(MISSING).isEmpty());
    }

    @Test
    void aStepByItsIndexPath() {
        assertTrue(text(MAP.step(PAGE_ID, 0)).startsWith("items jq '.items[]'"));
        assertTrue(text(MAP.step(PAGE_ID, 0, 0)).startsWith("store entry with {"));
        assertEquals("call detail(id = jq '$x' with { x = name })", text(MAP.step(PAGE_ID, 0, 1, 0)));
        assertEquals("process \"p\" yields q", text(MAP.step(PAGE_ID, 1)));
        assertEquals("call page(token = body, fromPage)", text(MAP.step(LOOP_ID, 0)));
        assertEquals(MAP.step(PAGE_ID, 0, 1, 0), MAP.find(ITEMS.step(STEPS, 1).step(STEPS, 0)));
        assertTrue(MAP.step(PAGE_ID, 2).isEmpty());
        assertTrue(MAP.step(LOOP_ID, 1).isEmpty());
        assertTrue(MAP.step(MISSING, 0).isEmpty());
    }

    @Test
    void theFieldsOfARequest() {
        assertEquals("\"${baseURL}/items?page=${fromPage}\"", find(PAGE.part("url")));
        assertEquals("\"Bearer ${token}\"", find(PAGE.part("headers").key("Authorization").index(0)));
        assertEquals("part a = \"x\"\n    part b file \"f\" = \"y\" charset \"UTF-8\"", find(PAGE.part(BODY)));
        StepAddress part = PAGE.part(BODY).part("parts").index(1);
        assertEquals("part b file \"f\" = \"y\" charset \"UTF-8\"", find(part));
        assertEquals("\"f\"", find(part.part("file")));
        assertEquals("\"y\"", find(part.part("value")));
        assertEquals("\"UTF-8\"", find(part.part("charset")));
        assertEquals("retry while 404 every 15s", find(PAGE.part("retry")));
        StepAddress accept = PAGE.part("accept").index(0);
        assertEquals("accept 200, 404 when jq '.code' is \"A\"", find(accept));
        assertEquals("404", find(accept.part("codes").index(1)));
        assertEquals("jq '.code' is \"A\"", find(accept.part(WHEN)));
        assertEquals("jq '.code'", find(accept.part(WHEN).part("query")));
        assertEquals("\"A\"", find(accept.part(WHEN).part("values").index(0)));
        assertEquals("token", find(PAGE.part("parameters").index(0)));
        assertEquals("fromPage", find(PAGE.part("parameters").index(1)));
        assertTrue(MAP.find(PAGE.part("parameters").index(2)).isEmpty());
        StepAddress detail = StepAddress.of(DETAIL);
        assertEquals("\"/${id}\"", find(detail.part("url")));
        assertEquals("body text \"t\"", find(detail.part(BODY)));
        assertEquals("\"t\"", find(detail.part(BODY).part("value")));
        assertTrue(MAP.find(detail.part("retry")).isEmpty());
    }

    @Test
    void theFieldsOfAFeed() {
        assertEquals("\"${baseURL}/items?page=${fromPage}\"", find(LOOP.part("url")));
        assertEquals("\"f\"", find(LOOP.part("headers").key("X-Feed").index(0)));
        StepAddress start = LOOP.part("start");
        assertEquals("start fromPage = get \"${baseURL}/first\" jq '.first'", find(start));
        assertEquals("fromPage", find(start.part(NAME)));
        assertEquals("\"${baseURL}/first\"", find(start.part("url")));
        assertEquals("jq '.first'", find(start.part("query")));
        assertEquals("call page(token = body, fromPage)", find(LOOP.step(STEPS, 0)));
        StepAddress next = LOOP.part("next");
        assertEquals("next fromPage = jq '.next' + 1", find(next));
        assertEquals("fromPage", find(next.part(NAME)));
        assertEquals("jq '.next'", find(next.part("query")));
        assertEquals("+ 1", find(next.part("add")));
        StepAddress stop = LOOP.part("stop");
        assertEquals("stop when jq '.page' >= jq '.pages'", find(stop));
        assertEquals("jq '.page'", find(stop.part("left")));
        assertEquals("jq '.pages'", find(stop.part("right")));
    }

    @Test
    void theFieldsOfACall() {
        StepAddress call = LOOP.step(STEPS, 0);
        assertEquals(PAGE_ID, find(call.part("target")));
        assertEquals(BODY, find(call.part(ARGUMENTS).key("token")));
        assertEquals("fromPage", find(call.part(ARGUMENTS).key("fromPage")));
        assertTrue(MAP.find(call.part(ARGUMENTS).key("other")).isEmpty());
    }

    @Test
    void theFieldsOfItemsStoreAndProcess() {
        assertEquals("jq '.items[]'", find(ITEMS.part(SPLIT)));
        assertEquals("jq '.id' | regex '[0-9]+'", find(ITEMS.part(KEY)));
        assertEquals("jq '.name' | regex '[a-z]+'", find(ITEMS.part("variables").key(NAME)));
        StepAddress store = ITEMS.step(STEPS, 0);
        assertEquals("entry", find(store.part(KEY)));
        assertEquals("\"${name}\"", find(store.part("state").key(NAME)));
        assertEquals("jq '.files[]'", find(ITEMS.step(STEPS, 1).part(SPLIT)));
        StepAddress process = PAGE.step(STEPS, 1);
        assertEquals("\"p\"", find(process.part("processor")));
        assertEquals("q", find(process.part("yields").index(0)));
    }

    @Test
    void thePartsOfAQuery() {
        StepAddress key = ITEMS.part(KEY);
        assertEquals("'[0-9]+'", find(key.part(TEXT_FIELD)));
        assertEquals("jq '.id'", find(key.part(INPUT)));
        assertEquals("'.id'", find(key.part(INPUT).part(TEXT_FIELD)));
        StepAddress variable = ITEMS.part("variables").key(NAME);
        assertEquals("'[a-z]+'", find(variable.part(TEXT_FIELD)));
        assertEquals("'.name'", find(variable.part(INPUT).part(TEXT_FIELD)));
        StepAddress argument = ITEMS.step(STEPS, 1).step(STEPS, 0).part(ARGUMENTS).key("id");
        assertEquals("x = name", find(argument.part("bindings").key("x")));
    }

    @Test
    void anAddressOnACallPathIsFoundInItsLastFunction() {
        StepAddress path = LOOP.step(STEPS, 0).function(PAGE_ID).step(STEPS, 0).part(SPLIT);
        assertEquals("jq '.items[]'", find(path));
        assertEquals(MAP.find(ITEMS.part(SPLIT)), MAP.find(path));
    }

    @Test
    void aPlaceIsADiagnosticsOriginAndRange() {
        SourcePlace place = MAP.topic().orElseThrow();
        assertEquals(new Diagnostic.Origin(FILE, 3, 3), place.origin());
        assertEquals(new Diagnostic.Range(place.start(), place.end()), place.range());
        assertEquals(FILE + ":3:3", place.toString());
    }

    @TestFactory
    Stream<DynamicTest> everyFunctionAndStepOfTheDocumentsHasAPlaceThatStartsWithItsWord() {
        return Texts.documents().stream().map(document -> DynamicTest.dynamicTest(Texts.name(document), () -> {
            String text = Texts.read(document);
            ReadResult result = SpecificationReader.read(document.getFileName().toString(), text);
            Specification specification = result.specification();
            int places = 0;
            for (Function function : specification.functions().values()) {
                String word = switch (function) {
                    case Request request -> request.method().name().toLowerCase();
                    case Feed _ -> "feed";
                    case Crawl _ -> "crawl";
                    case Journey _ -> "journey";
                    case Connector connector -> connector.feature();
                };
                String head = word + " " + function.id();
                String at = at(text, result.sourceMap().function(function.id()));
                assertTrue(at.startsWith(head + " ") || at.startsWith(head + "("), function.id());
                assertEquals(function.id(), at(text, result.sourceMap().functionName(function.id())));
                places++;
                places += steps(text, result.sourceMap(), function.id(), new ArrayList<>(), steps(function));
            }
            assertTrue(places > 0);
        }));
    }

    private static List<Step> steps(Function function) {
        return switch (function) {
            case Request request -> request.steps();
            case Feed feed -> feed.steps();
            case Crawl _, Connector _ -> List.of();
            case Journey journey -> journey.steps();
        };
    }

    // checks every step under the path and gives their number
    private static int steps(String text, SourceMap map, String functionId, List<Integer> path, List<Step> steps) {
        int count = 0;
        for (int i = 0; i < steps.size(); i++) {
            Step step = steps.get(i);
            path.add(i);
            int[] nested = path.subList(1, path.size()).stream().mapToInt(Integer::intValue).toArray();
            String found = at(text, map.step(functionId, path.getFirst(), nested));
            assertTrue(found.startsWith(word(step)), functionId + path + ": " + found);
            count++;
            count += switch (step) {
                case Items items -> steps(text, map, functionId, path, items.steps());
                case Each each -> steps(text, map, functionId, path, each.steps());
                default -> 0;
            };
            path.removeLast();
        }
        return count;
    }

    private static String word(Step step) {
        return switch (step.kind()) {
            case "Process" -> "process";
            default -> step.kind().toLowerCase();
        };
    }

    private static String at(String text, Optional<SourcePlace> place) {
        SourcePlace found = place.orElseThrow();
        return text.substring(found.start(), found.end());
    }
}
