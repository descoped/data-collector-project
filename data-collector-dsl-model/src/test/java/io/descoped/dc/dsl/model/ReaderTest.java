package io.descoped.dc.dsl.model;

import io.descoped.dc.api.model.FunctionCall;
import io.descoped.dc.api.model.Literal;
import io.descoped.dc.api.model.Query;
import io.descoped.dc.api.model.Reference;
import io.descoped.dc.api.model.Setting;
import io.descoped.dc.api.model.Specification;
import io.descoped.dc.api.model.Template;
import io.descoped.dc.api.model.Value;
import io.descoped.dc.api.model.api.Accept;
import io.descoped.dc.api.model.api.Call;
import io.descoped.dc.api.model.api.Comparison;
import io.descoped.dc.api.model.api.Feed;
import io.descoped.dc.api.model.api.Form;
import io.descoped.dc.api.model.api.Items;
import io.descoped.dc.api.model.api.LanguageQuery;
import io.descoped.dc.api.model.api.Multipart;
import io.descoped.dc.api.model.api.Next;
import io.descoped.dc.api.model.api.Part;
import io.descoped.dc.api.model.api.Request;
import io.descoped.dc.api.model.api.ResponseBody;
import io.descoped.dc.api.model.api.Retry;
import io.descoped.dc.api.model.api.Source;
import io.descoped.dc.api.model.api.Start;
import io.descoped.dc.api.model.api.StatusRange;
import io.descoped.dc.api.model.api.Stop;
import io.descoped.dc.api.model.api.StoreStep;
import io.descoped.dc.api.model.api.StreamFormat;
import io.descoped.dc.api.model.api.StreamItems;
import io.descoped.dc.api.model.auth.Audience;
import io.descoped.dc.api.model.auth.ClientProof;
import io.descoped.dc.api.model.auth.LoginRequest;
import io.descoped.dc.api.model.auth.OAuthGrant;
import io.descoped.dc.api.model.auth.OAuthLogin;
import io.descoped.dc.api.model.auth.RequestLogin;
import io.descoped.dc.api.plan.StepAddress;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;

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
        Specification specification = read("specification S \"s\" {\n  uses api 1, jq 1, xpath 1, regex 1\n  topic \"t\"\n  " + method + " f \"" + URL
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
                  uses api 1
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

    // a whole number and true or false are a query of themselves, and a name alone reads the value of the name
    @Test
    void aLiteralTermIsALiteralAndANameIsAReference() {
        assertEquals(new Literal(0L), argument("0"));
        assertEquals(new Literal(-3L), argument("-3"));
        assertEquals(new Literal(true), argument("true"));
        assertEquals(new Reference("x"), argument("x"));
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
    void aStringIsATemplateASettingIsASettingAndACallIsACall() {
        Specification specification = read("""
                specification S "s" {
                  uses api 1, sign 1
                  topic "t"
                  parameter plain = "a \\"quoted\\" \\\\ and \\$5"
                  parameter template = "${base}/x?y=${sign.hmac('}', base, 2, false, setting 'k')}"
                  parameter setting = setting 'a.b'
                  parameter call = sign.hmac(base)

                  get f "${url}" {
                    store a
                  }
                }
                """);
        Map<String, Value> parameters = specification.parameters();
        assertEquals(new Template("a \"quoted\" \\ and $5"), parameters.get("plain"));
        Template template = new Template("${base}/x?y=${sign.hmac('}', base, 2, false, setting 'k')}");
        assertEquals(template, parameters.get("template"));
        assertEquals(new FunctionCall("sign", "hmac", List.of(new Template("}"), new Reference("base"),
                new Literal(2L), new Literal(false), new Setting("k"))), ((Template.Call) template.parts().get(2)).call());
        assertEquals(new Setting("a.b"), parameters.get("setting"));
        assertEquals(new FunctionCall("sign", "hmac", List.of(new Reference("base"))), parameters.get("call"));
        assertEquals(new Template("${url}"), ((Request) specification.functions().get("f")).url());
    }

    // a whole number and true or false are a Literal, wherever a value is taken
    @Test
    void aNumberAndABooleanAreLiterals() {
        Specification specification = read("""
                specification S "s" {
                  uses api 1, jq 1
                  topic "t"
                  parameter size = 5
                  parameter below = -9223372036854775808
                  parameter flag = true
                  source "https://example.org" {
                    header X-Size = 20
                  }

                  get f "u" {
                    items jq '.[]' key jq '.id' {
                      store false with {
                        done = true
                      }
                    }
                  }
                }
                """);
        assertEquals(List.of(new Literal(20L)), specification.sourceHeaders().get("X-Size"));
        assertEquals(new Literal(5L), specification.parameters().get("size"));
        assertEquals(new Literal(Long.MIN_VALUE), specification.parameters().get("below"));
        assertEquals(new Literal(true), specification.parameters().get("flag"));
        Items items = (Items) ((Request) specification.functions().get("f")).steps().getFirst();
        assertEquals(new StoreStep(new Literal(false), Map.of("done", new Literal(true))), items.steps().getFirst());
    }

    @Test
    void storeNameHasTheKeyOfThatNameAndAValueIsTheKey() {
        Items items = (Items) request(GET, """
                    items jq '.[]' key jq '.id' {
                      store entry
                      store "file-${id}" with {
                        a = "${a}"
                        b = "b"
                      }
                      store "${key}"
                    }""").steps().getFirst();
        assertEquals(new StoreStep(new Template("entry"), Map.of()), items.steps().get(0));
        StoreStep withState = (StoreStep) items.steps().get(1);
        assertEquals(new Template("file-${id}"), withState.key());
        assertEquals(List.of(A, B), List.copyOf(withState.state().keySet()));
        assertEquals(new Template("${a}"), withState.state().get(A));
        assertEquals(new StoreStep(new Template("${key}"), Map.of()), items.steps().get(2));
    }

    @Test
    void allPartLinesOfARequestMakeOneMultipartBody() {
        Request request = request("post", """
                    header X = "1"
                    part name = "a"
                    header X = "2"
                    part file file "f.txt" = "${content}" charset "ISO-8859-1"
                    store a""");
        Multipart body = assertInstanceOf(Multipart.class, request.body());
        assertEquals(List.of(new Part("name", null, new Template(A), null),
                new Part("file", new Template("f.txt"), new Template("${content}"), "ISO-8859-1")), body.parts());
        assertEquals(Map.of("X", List.of(new Template("1"), new Template("2"))), request.headers());
    }

    @Test
    void aFormBody() {
        Request request = request("post", """
                    body form
                      "grant_type=client_credentials"
                    store a""");
        assertEquals(new Form(new Template("grant_type=client_credentials")), request.body());
    }

    // an oauth login has its lines as the fields of the model, and a login by requests may use it in a request
    @Test
    void anOAuthLoginAndALoginWhoseRequestUsesIt() {
        String text = """
                specification S "s" {
                  uses api 1, auth 1, jq 1
                  topic "t"
                  source "https://api.example.org"

                  auth maskinporten oauth {
                    issuer "https://test.maskinporten.no/"
                    client id setting 'client.id'
                    client certificate "certs"
                    grant jwt bearer
                    scope "a:b"
                    resource "https://api.example.org/"
                    claim consumer_org = "999999999"
                    for "https://files.example.org"
                  }

                  auth exchange {
                    get "/exchange" {
                      auth maskinporten
                      next token = body
                    }
                    header Authorization = "Bearer ${token}"
                  }

                  get f "/f" {
                    auth exchange
                    store a
                  }
                }
                """;
        ReadResult result = Texts.valid(text);
        Specification specification = result.specification();
        assertEquals(new OAuthLogin("maskinporten", new Template("https://test.maskinporten.no/"),
                new Setting("client.id"), new ClientProof(ClientProof.Kind.CERTIFICATE, "certs"), OAuthGrant.JWT_BEARER, null, null, null, new Template("a:b"), null,
                List.of(new Template("https://api.example.org/")), Map.of("consumer_org", new Template("999999999")), Audience.ISSUER, null, null,
                List.of(new Template("https://files.example.org"))), specification.logins().getFirst());
        RequestLogin exchange = assertInstanceOf(RequestLogin.class, specification.logins().get(1));
        LoginRequest request = exchange.requests().getFirst();
        assertEquals("maskinporten", request.login());
        assertEquals(List.of(new Next("token", new ResponseBody())), request.next());
        SourceMap map = result.sourceMap();
        StepAddress oauth = StepAddress.login("maskinporten");
        assertEquals("issuer \"https://test.maskinporten.no/\"", at(text, map.find(oauth.part("issuer"))));
        assertEquals("client id setting 'client.id'", at(text, map.find(oauth.part("clientId"))));
        assertEquals("client certificate \"certs\"", at(text, map.find(oauth.part("client"))));
        assertEquals("grant jwt bearer", at(text, map.find(oauth.part("grant"))));
        assertEquals("scope \"a:b\"", at(text, map.find(oauth.part("scope"))));
        assertEquals("resource \"https://api.example.org/\"", at(text, map.find(oauth.part("resources").index(0))));
        assertEquals("claim consumer_org = \"999999999\"", at(text, map.find(oauth.part("claims")
                .key("consumer_org"))));
        assertEquals("for \"https://files.example.org\"", at(text, map.find(oauth.part("origins").index(0))));
        assertEquals("maskinporten", at(text, map.find(StepAddress.login("exchange").part("requests").index(0)
                .part("login"))));
    }

    // audience token endpoint is the model's audience, at its place in the text; without the line, the issuer; the
    // printer writes the line back after the grant, and nothing for the issuer
    @Test
    void anOAuthLoginsAudience() {
        String text = """
                specification S "s" {
                  uses api 1, auth 1
                  topic "t"
                  source "https://api.example.org"

                  auth entra oauth {
                    issuer "https://login.example.org/tenant/v2.0"
                    client id "client"
                    client certificate "certs"
                    audience token endpoint
                    grant client credentials
                    scope "https://api.example.org/.default"
                  }

                  get f "/f" {
                    auth entra
                    store a
                  }
                }
                """;
        ReadResult result = Texts.valid(text);
        OAuthLogin login = (OAuthLogin) result.specification().logins().getFirst();
        assertEquals(Audience.TOKEN_ENDPOINT, login.audience());
        assertEquals("audience token endpoint", at(text, result.sourceMap().find(StepAddress.login("entra")
                .part("audience"))));
        String printed = SpecificationPrinter.print(result.specification()).text();
        assertTrue(printed.contains("    grant client credentials\n    audience token endpoint\n"), printed);
        OAuthLogin issuer = (OAuthLogin) Texts.valid(text.replace("    audience token endpoint\n", ""))
                .specification().logins().getFirst();
        assertEquals(Audience.ISSUER, issuer.audience());
        assertFalse(SpecificationPrinter.print(Texts.valid(text.replace("    audience token endpoint\n", ""))
                .specification()).text().contains("audience"));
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
    void aFeedHasItsStartItsStepsItsNextAndItsStop() {
        Specification specification = read("""
                specification S "s" {
                  uses api 1, jq 1
                  topic "t"
                  source "https://example.org" {
                    certificate "certs"
                  }

                  feed loop "/?from=${from}" {
                    header Accept = "a"
                    start from = get "/first" jq '.first'
                    call page(a = jq '.a', b)
                    next from = jq '.next'
                    stop when jq '.page' >= 10
                  }

                  feed values "https://example.org?page=${page}" {
                    start page = 1
                    next page = jq '.next'
                  }

                  get page "https://example.org" {
                    store page
                  }
                }
                """);
        Feed loop = (Feed) specification.functions().get("loop");
        assertEquals(Start.get("from", new Template("/first"), jq(".first")), loop.start());
        assertEquals(new Call("page", Map.of(A, jq(".a"), B, new Reference(B))), loop.steps().getFirst());
        assertEquals(new Next("from", jq(".next")), loop.next());
        assertEquals(new Stop(jq(".page"), Comparison.GREATER_OR_EQUAL, new Literal(10L)), loop.stop());
        assertEquals(List.of(new Template("a")), loop.headers().get("Accept"));
        Feed values = (Feed) specification.functions().get("values");
        assertEquals(Start.of("page", new Literal(1L)), values.start());
        assertEquals(List.of(), values.steps());
        assertNull(values.stop());
        assertEquals("certs", specification.certificate());
        assertEquals(Source.unlimited(new Template("https://example.org"), Map.of(), "certs"), specification.source());
    }

    @Test
    void aNameWrittenAsAStringIsItsTextInTheModelAndTheSourceMapFindsIt() {
        String text = """
                specification S "s" {
                  uses api 1, auth 1
                  topic "t"
                  source "https://example.org" {
                    header "X-Api.Version" = "1"
                  }
                  auth grant oauth {
                    issuer "https://i.example/"
                    client id "c"
                    client certificate "b"
                    grant jwt bearer
                    claim "https://example.org/role" = "reader"
                  }

                  post f "https://example.org" {
                    header "a \\"b\\" \\\\ \\$" = "v"
                    part "file[]" = "x"
                    store entry with {
                      "get" = "1"
                      post = "2"
                    }
                  }
                }
                """;
        ReadResult result = Texts.valid(text);
        Specification specification = result.specification();
        assertEquals(List.of("X-Api.Version"), List.copyOf(specification.sourceHeaders().keySet()));
        assertEquals(List.of("https://example.org/role"),
                List.copyOf(((OAuthLogin) specification.logins().getFirst()).claims().keySet()));
        Request request = (Request) specification.functions().get("f");
        assertEquals(List.of("a \"b\" \\ $"), List.copyOf(request.headers().keySet()));
        assertEquals("file[]", ((Multipart) request.body()).parts().getFirst().name());
        assertEquals(List.of(GET, "post"), List.copyOf(((StoreStep) request.steps().getFirst()).state().keySet()));
        SourceMap map = result.sourceMap();
        assertEquals("header \"X-Api.Version\" = \"1\"", at(text, map.header("X-Api.Version", 0)));
        assertEquals("claim \"https://example.org/role\" = \"reader\"", at(text,
                map.find(StepAddress.login("grant").part("claims").key("https://example.org/role"))));
        StepAddress function = StepAddress.of("f");
        assertEquals("\"v\"", at(text, map.find(function.part("headers").key("a \"b\" \\ $").index(0))));
        assertEquals("part \"file[]\" = \"x\"", at(text, map.find(function.part("body").part("parts").index(0))));
        assertEquals("\"1\"", at(text, map.find(function.step("steps", 0).part("state").key(GET))));
    }

    @Test
    void aBlankNameWrittenAsAStringIsBlankText() {
        ReadResult result = SpecificationReader.read("test.dc", """
                specification S "s" {
                  uses api 1
                  topic "t"
                  source "u" { header " " = "1" }

                  get f "https://example.org" {
                    store entry with {
                      "　" = "1"
                    }
                  }
                }
                """);
        assertNull(result.specification());
        assertEquals("""
                4:23 [69-72] model.blank-text: the name of the header is blank
                8:7 [143-146] model.blank-text: the name of the state entry is blank""",
                Texts.diagnostics(result.diagnostics()));
    }

    private static String at(String text, Optional<SourcePlace> place) {
        SourcePlace found = place.orElseThrow();
        return text.substring(found.start(), found.end());
    }

    @Test
    void theReaderTakesNoNull() {
        assertThrows(NullPointerException.class, () -> SpecificationReader.read(null, ""));
        assertThrows(NullPointerException.class, () -> SpecificationReader.read("test.dc", null));
    }

    private static LanguageQuery jq(String text) {
        return new LanguageQuery("jq", text, null, Map.of());
    }
}
