package io.descoped.dc.dsl.model;

import io.descoped.dc.api.model.FeatureVersion;
import io.descoped.dc.api.model.Function;
import io.descoped.dc.api.model.FunctionCall;
import io.descoped.dc.api.model.Literal;
import io.descoped.dc.api.model.Login;
import io.descoped.dc.api.model.Query;
import io.descoped.dc.api.model.Reference;
import io.descoped.dc.api.model.Setting;
import io.descoped.dc.api.model.Specification;
import io.descoped.dc.api.model.Template;
import io.descoped.dc.api.model.Value;
import io.descoped.dc.api.model.api.Accept;
import io.descoped.dc.api.model.api.AcceptWhen;
import io.descoped.dc.api.model.api.Call;
import io.descoped.dc.api.model.api.Comparison;
import io.descoped.dc.api.model.api.Each;
import io.descoped.dc.api.model.api.Feed;
import io.descoped.dc.api.model.api.Form;
import io.descoped.dc.api.model.api.Items;
import io.descoped.dc.api.model.api.LanguageQuery;
import io.descoped.dc.api.model.api.Method;
import io.descoped.dc.api.model.api.Multipart;
import io.descoped.dc.api.model.api.Next;
import io.descoped.dc.api.model.api.Part;
import io.descoped.dc.api.model.api.ProcessStep;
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
import io.descoped.dc.api.model.api.Text;
import io.descoped.dc.api.model.auth.Audience;
import io.descoped.dc.api.model.auth.ClientProof;
import io.descoped.dc.api.model.auth.LoginRequest;
import io.descoped.dc.api.model.auth.OAuthGrant;
import io.descoped.dc.api.model.auth.OAuthLogin;
import io.descoped.dc.api.model.auth.RequestLogin;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * The printed text of one model that has every kind of record, every optional field and each writing that is not the
 * plain one (a store key that is a name, a store key true written as a string, a range of one code, a duration in its
 * largest unit, escapes in a string, a binding to its own name), and whole numbers and booleans, built here: the golden file {@code src/test/resources/printer/every-kind.dc}. The text
 * reads back as the model. Run with {@code -Dgolden.update=true} to rewrite it after a deliberate change.
 */
class PrintedGoldenTest {

    private static final Path GOLDEN = Texts.RESOURCES.resolve("printer/every-kind.dc");
    private static final String TOKEN = "token";
    private static final Map<String, FeatureVersion> USES = uses("api", "auth", "jq", "xpath", "regex", "sign");

    private static Map<String, FeatureVersion> uses(String... features) {
        Map<String, FeatureVersion> uses = new LinkedHashMap<>();
        for (String feature : features) {
            uses.put(feature, FeatureVersion.of(1));
        }
        return uses;
    }
    private static final String FIRST_PAGE = "firstPage";
    private static final String FROM_PAGE = "fromPage";
    private static final String PAGE = "page";
    private static final String ID = "id";
    private static final String GRANT = "grant";

    @Test
    void aModelOfEveryKindPrintsAsItsGoldenText() {
        Specification model = model();
        String text = Printed.text(model, "every kind");
        Texts.assertGolden(text, GOLDEN);
        Printed.assertReadsBack(model, text, "every kind");
        assertEquals(model, Texts.valid(text).specification());
    }

    private static Specification model() {
        Map<String, Value> parameters = new LinkedHashMap<>();
        parameters.put("host", new Template("example.org"));
        parameters.put(FIRST_PAGE, new Literal(1L));
        parameters.put("pageSize", new Literal(20L));
        parameters.put("below", new Literal(Long.MIN_VALUE));
        parameters.put("verbose", new Literal(true));
        Map<String, Function> functions = new LinkedHashMap<>();
        for (Function function : List.of(grant(), loop(), links(), page(), download(), upload(), remove())) {
            functions.put(function.id(), function);
        }
        return new Specification("EVERY-KIND", "Every \"kind\", \\ and ${a}", USES, new Template("every-kind-${host}"),
                parameters, Source.unlimited(new Template("https://${host}/api"), headers(), "client-certs"),
                logins(), functions, GRANT);
    }

    // an oauth login, and a login by requests whose request uses it
    private static List<Login> logins() {
        Login oauth = new OAuthLogin(GRANT, new Template("https://login.example.org/"), new Setting("grant.clientId"),
                new ClientProof(ClientProof.Kind.CERTIFICATE, "jwt-certs"), OAuthGrant.JWT_BEARER, null, null, null, new Template("read write"), null,
                List.of(new Template("https://example.org/resource")), Map.of("consumer_org",
                new Template("999999999")), Audience.ISSUER, null, null, List.of(new Template("https://files.example.org")));
        Login session = new RequestLogin("session", List.of(new LoginRequest(Method.POST, new Template("/session"),
                GRANT, Map.of(), null, null, null, List.of(), List.of(new Next("id", jq(".id"))), jq(".ttl"))),
                Map.of("X-Session", List.of(new Template("${id}"))), List.of());
        return List.of(oauth, session);
    }

    private static Map<String, List<Value>> headers() {
        Map<String, List<Value>> headers = new LinkedHashMap<>();
        headers.put("Accept", List.of(new Template("application/json"), new Template("${accept}")));
        headers.put("X-Sign", List.of(new FunctionCall("sign", "hmac", List.of(new Reference("host"),
                new Template("x'y"), new Literal(-2L), new Literal(true), new Setting("sign.key")))));
        return headers;
    }

    private static Request grant() {
        return new Request(GRANT, List.of(), Method.POST, new Template("/token"), "session", null, null, Map.of(),
                new Form(new Template("grant_type=client_credentials")), null,
                List.of(), List.of(new Call("loop", Map.of(TOKEN, jq(".access_token")))));
    }

    // a feed of every request line, whose start is a value and whose pages stop by a comparison
    private static Feed loop() {
        Map<String, Query> arguments = new LinkedHashMap<>();
        arguments.put(TOKEN, new Reference(TOKEN));
        arguments.put(FROM_PAGE, new Reference(FROM_PAGE));
        return new Feed("loop", List.of(TOKEN), new Template("/items?page=${fromPage}"), null,
                null, null, Map.of("Authorization", List.of(new Template("Bearer ${token}"))),
                new Retry(503, Duration.ofSeconds(1)),
                List.of(new Accept(List.of(new StatusRange(200, 200), new StatusRange(404, 404)), null)),
                Start.of(FROM_PAGE, new Template("${firstPage}")),
                List.of(new Call(PAGE, arguments)),
                new Next(FROM_PAGE, jq(".page"), 1L),
                new Stop(jq(".page"), Comparison.GREATER_OR_EQUAL, jq(".pages")), List.of(), null);
    }

    // a feed whose start is a request and whose pages end only when next gives nothing
    private static Feed links() {
        return new Feed("links", List.of(), new Template("${nextURL}"), null, null, null, Map.of(), null, List.of(),
                Start.get("nextURL", new Template("/first"), jq(".next")),
                List.of(new Items(jq(".items[]"), jq(".id"), Map.of(), List.of(new StoreStep(new Template("entry"),
                        Map.of())))), new Next("nextURL", jq(".next")), null, List.of(), null);
    }

    private static Request page() {
        Map<String, Query> arguments = new LinkedHashMap<>();
        arguments.put("body", new ResponseBody());
        arguments.put("sum", new LanguageQuery("jq", ".x | $v + $w + 1", null, bindings()));
        arguments.put("one", new Literal(1L));
        arguments.put("name", new Reference("name"));
        arguments.put(TOKEN, new Reference(TOKEN));
        arguments.put(ID, new Reference("key"));
        Items items = new Items(jq(".items[]"), new LanguageQuery("regex", "[0-9]+", jq(".id"), Map.of()),
                Map.of("name", jq(".name")), List.of(
                new StoreStep(new Template("entry"), Map.of(ID, new Template("${key}"))),
                new StoreStep(new Template("file-${id}"), Map.of()),
                new StoreStep(new Template("true"), Map.of("count", new Literal(-7L))),
                new StoreStep(new Literal(false), Map.of()),
                new Each(jq(".parts[]"), List.of(new Call("part", arguments))),
                new ProcessStep("processor", List.of("one", "two"))));
        return new Request(PAGE, List.of(TOKEN, FROM_PAGE), Method.GET, new Template("/items?page=${fromPage}"), null,
                null, null, Map.of("Authorization", List.of(new Template("Bearer ${token}"))), null, null,
                List.of(new Accept(List.of(new StatusRange(200, 206)), null),
                        new Accept(List.of(new StatusRange(404, 404), new StatusRange(410, 410)),
                                new AcceptWhen(new LanguageQuery("xpath", "/error/code", null, Map.of()),
                                        List.of("E-1", "it's \"quoted\"")))),
                List.of(items));
    }

    private static Map<String, String> bindings() {
        Map<String, String> bindings = new LinkedHashMap<>();
        bindings.put("v", "v");
        bindings.put("w", TOKEN);
        return bindings;
    }

    private static Request download() {
        return new Request("download", List.of(), Method.GET,
                new Template("${downloadURL}?sig=${sign.hmac(downloadURL)}"), null, null, null, Map.of(), null,
                new Retry(503, Duration.ofSeconds(15)), List.of(), List.of(
                new Items(new StreamItems(StreamFormat.JSON), jq(".id"), Map.of(), List.of(
                        new StoreStep(new Template("file-${key}"), Map.of()))),
                new Items(new StreamItems(StreamFormat.XML), new LanguageQuery("xpath", "/entry/@id", null,
                        Map.of()), Map.of(), List.of(new StoreStep(new Template("entry"), Map.of())))));
    }

    private static Request upload() {
        return new Request("upload", List.of(), Method.PUT, new Template("/upload"), null, null, null, Map.of(),
                new Multipart(List.of(new Part("file", new Template("a.txt"), new Template("content"), "UTF-8"),
                        new Part("note", null, new Template("${note}"), null))),
                new Retry(429, Duration.ofMillis(1500)), List.of(), List.of());
    }

    private static Request remove() {
        return new Request("remove", List.of(), Method.DELETE, new Template("https://${host}/items"), null, null, null,
                Map.of(),
                new Text(new Template("{\"all\": true}")), new Retry(503, Duration.ofHours(2)), List.of(),
                List.of());
    }

    private static LanguageQuery jq(String text) {
        return new LanguageQuery("jq", text, null, Map.of());
    }
}
