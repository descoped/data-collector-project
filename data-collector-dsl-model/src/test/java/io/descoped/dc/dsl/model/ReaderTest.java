package io.descoped.dc.dsl.model;

import io.descoped.dc.api.model.Accept;
import io.descoped.dc.api.model.Call;
import io.descoped.dc.api.model.Eval;
import io.descoped.dc.api.model.Expression;
import io.descoped.dc.api.model.Form;
import io.descoped.dc.api.model.Items;
import io.descoped.dc.api.model.LanguageQuery;
import io.descoped.dc.api.model.Multipart;
import io.descoped.dc.api.model.Paginate;
import io.descoped.dc.api.model.Part;
import io.descoped.dc.api.model.Query;
import io.descoped.dc.api.model.Request;
import io.descoped.dc.api.model.ResponseBody;
import io.descoped.dc.api.model.Retry;
import io.descoped.dc.api.model.Sign;
import io.descoped.dc.api.model.Specification;
import io.descoped.dc.api.model.StatusRange;
import io.descoped.dc.api.model.Store;
import io.descoped.dc.api.model.StreamFormat;
import io.descoped.dc.api.model.StreamItems;
import io.descoped.dc.api.model.Template;
import io.descoped.dc.api.model.Value;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The readings the text alone does not say: the start function, how a pipeline nests, what a string and an
 * expression are, <code>store name</code>, the parts and the accept lines of a request, and the numbers.
 */
class ReaderTest {

    private static final String URL = "https://example.org";
    private static final String GET = "get";
    private static final String A = "a";
    private static final String B = "b";
    private static final String C = "c";

    private static Specification read(String text) {
        return Texts.valid(text).specification();
    }

    // a specification with one get function holding the lines, and a second function the steps may call
    private static Request request(String method, String lines) {
        Specification specification = read("specification S \"s\" {\n  topic \"t\"\n  " + method + " f \"" + URL
                + "\" {\n" + lines + "\n  }\n\n  get g \"" + URL + "\" {\n    store g\n  }\n}\n");
        return (Request) specification.functions().get("f");
    }

    private static Query argument(String query) {
        Call call = (Call) request(GET, "    call g(a = " + query + ")").steps().getFirst();
        return call.arguments().get(A);
    }

    @Test
    void theStartFunctionIsTheFirstFunction() {
        Specification specification = read("""
                specification S "s" {
                  topic "t"

                  get second "https://example.org" {
                    call first()
                  }

                  get first "https://example.org" {
                    store a
                  }
                }
                """);
        assertEquals("second", specification.start());
        assertEquals(List.of("second", "first"), List.copyOf(specification.functions().keySet()));
    }

    @Test
    void aPipelineNestsEachLaterTermTakingTheOneBeforeAsItsInput() {
        LanguageQuery regex = assertInstanceOf(LanguageQuery.class, argument("jq '.a' | xpath '/b' | regex 'c'"));
        assertEquals("regex", regex.language());
        assertEquals(C, regex.text());
        LanguageQuery xpath = assertInstanceOf(LanguageQuery.class, regex.input());
        assertEquals("/b", xpath.text());
        LanguageQuery jq = assertInstanceOf(LanguageQuery.class, xpath.input());
        assertEquals(".a", jq.text());
        assertNull(jq.input());
    }

    @Test
    void anExpressionTermIsAnEval() {
        Eval eval = assertInstanceOf(Eval.class, argument("jq '.page' as page | ${page + 1}"));
        assertEquals(new LanguageQuery("jq", ".page", null, Map.of()), eval.input());
        assertEquals("page", eval.bind());
        assertEquals("page + 1", eval.expression().text());
        assertEquals(new Eval(null, null, new Expression("x")), argument("${x}"));
        Eval twice = assertInstanceOf(Eval.class, argument("${a} as b | ${b} as c | ${c}"));
        assertEquals(C, twice.bind());
        assertEquals(new Eval(new Eval(null, null, new Expression(A)), B, new Expression(B)), twice.input());
    }

    @Test
    void theResponseTermsAndTheBindings() {
        assertEquals(new ResponseBody(), argument("body"));
        assertEquals(new LanguageQuery("regex", "x", new ResponseBody(), Map.of()), argument("body | regex 'x'"));
        assertEquals(new StreamItems(StreamFormat.JSON), argument("json-items"));
        assertEquals(new StreamItems(StreamFormat.XML), argument("xml-items"));
        LanguageQuery bound = assertInstanceOf(LanguageQuery.class, argument("jq '$a, $b' with { a, b = c }"));
        assertEquals(Map.of(A, A, B, C), bound.bindings());
        assertEquals(List.of(A, B), List.copyOf(bound.bindings().keySet()));
        assertEquals("$a, $b", bound.text());
    }

    @Test
    void aStringIsATemplateAndAnExpressionAloneIsAnExpression() {
        Specification specification = read("""
                specification S "s" {
                  topic "t"
                  var plain = "a \\"quoted\\" \\\\ and \\$5"
                  var template = "${base}/x?y=${'}'}"
                  var expression = ${cast.toLong(1) + 1}
                  var none

                  get f ${url} {
                    store a
                  }
                }
                """);
        Map<String, Value> variables = specification.variables();
        assertEquals(new Template("a \"quoted\" \\ and $5"), variables.get("plain"));
        assertEquals(new Template("${base}/x?y=${'}'}"), variables.get("template"));
        assertEquals(new Expression("cast.toLong(1) + 1"), variables.get("expression"));
        assertTrue(variables.containsKey("none"));
        assertNull(variables.get("none"));
        assertEquals(new Expression("url"), ((Request) specification.functions().get("f")).url());
    }

    @Test
    void storeNameHasTheKeyOfThatNameAndAValueIsTheKey() {
        Items items = (Items) request(GET, """
                    items jq '.[]' key jq '.id' {
                      store entry
                      store "file-${id}" with {
                        a = ${a}
                        b = "b"
                      }
                      store ${key}
                    }""").steps().getFirst();
        assertEquals(new Store(new Template("entry"), Map.of()), items.steps().get(0));
        Store withState = (Store) items.steps().get(1);
        assertEquals(new Template("file-${id}"), withState.key());
        assertEquals(List.of(A, B), List.copyOf(withState.state().keySet()));
        assertEquals(new Expression(A), withState.state().get(A));
        assertEquals(new Store(new Expression("key"), Map.of()), items.steps().get(2));
    }

    @Test
    void allPartLinesOfARequestMakeOneMultipartBody() {
        Request request = request("post", """
                    header X = "1"
                    part name = "a"
                    header X = "2"
                    part file file "f.txt" = ${content} charset "ISO-8859-1"
                    store a""");
        Multipart body = assertInstanceOf(Multipart.class, request.body());
        assertEquals(List.of(new Part("name", null, new Template(A), null),
                new Part("file", new Template("f.txt"), new Expression("content"), "ISO-8859-1")), body.parts());
        assertEquals(Map.of("X", List.of(new Template("1"), new Template("2"))), request.headers());
    }

    @Test
    void aSignedBody() {
        Request request = request("post", """
                    body form sign grant as TOKEN
                      "assertion=${TOKEN}"
                    store a""");
        assertEquals(new Form(new Template("assertion=${TOKEN}"), new Sign("grant", "TOKEN")), request.body());
    }

    @Test
    void oneAcceptLineIsOneAcceptAndASingleCodeIsARangeOfOne() {
        Request request = request(GET, """
                    accept 200..206, 410
                    accept 404 when jq '.code' is "A", "B"
                    retry while 429 every 500ms
                    store a""");
        assertEquals(new Accept(List.of(new StatusRange(200, 206), new StatusRange(410, 410)), null),
                request.accept().get(0));
        Accept when = request.accept().get(1);
        assertEquals(List.of(new StatusRange(404, 404)), when.codes());
        assertEquals(List.of("A", "B"), when.when().values());
        assertEquals(new LanguageQuery("jq", ".code", null, Map.of()), when.when().query());
        assertEquals(new Retry(429, Duration.ofMillis(500)), request.retry());
        assertNull(request.body());
    }

    @Test
    void aDurationIsADurationOfItsUnit() {
        assertEquals(Duration.ofSeconds(15), request(GET, "    retry while 404 every 15s\n    store a").retry()
                .every());
        assertEquals(Duration.ofMinutes(2), request(GET, "    retry while 404 every 2m\n    store a").retry()
                .every());
        assertEquals(Duration.ofHours(1), request(GET, "    retry while 404 every 1h\n    store a").retry()
                .every());
    }

    @Test
    void aPaginateWithoutReadAheadOrKeepPages() {
        Specification specification = read("""
                specification S "s" {
                  topic "t"
                  limit 10 entries
                  certificate "certs"

                  paginate loop {
                    cursor from = nextPage
                    until ${nextPage > last}
                    call page() require a, b
                  }

                  get page "https://example.org" {
                    next nextPage = jq '.next'
                  }
                }
                """);
        Paginate paginate = (Paginate) specification.functions().get("loop");
        assertEquals(0, paginate.readAhead());
        assertFalse(paginate.keepPages());
        assertEquals(List.of(A, B), paginate.page().require());
        assertEquals(10L, specification.entryLimit());
        assertEquals("certs", specification.certificate());
    }

    @Test
    void theReaderTakesNoNull() {
        assertThrows(NullPointerException.class, () -> SpecificationReader.read(null, ""));
        assertThrows(NullPointerException.class, () -> SpecificationReader.read("test.dc", null));
    }
}
