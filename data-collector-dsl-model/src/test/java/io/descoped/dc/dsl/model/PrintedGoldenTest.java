package io.descoped.dc.dsl.model;

import io.descoped.dc.api.model.Accept;
import io.descoped.dc.api.model.AcceptWhen;
import io.descoped.dc.api.model.Call;
import io.descoped.dc.api.model.Comparison;
import io.descoped.dc.api.model.Each;
import io.descoped.dc.api.model.Eval;
import io.descoped.dc.api.model.Expression;
import io.descoped.dc.api.model.Feed;
import io.descoped.dc.api.model.Form;
import io.descoped.dc.api.model.Function;
import io.descoped.dc.api.model.Items;
import io.descoped.dc.api.model.JwtIdentity;
import io.descoped.dc.api.model.LanguageQuery;
import io.descoped.dc.api.model.Literal;
import io.descoped.dc.api.model.Method;
import io.descoped.dc.api.model.Multipart;
import io.descoped.dc.api.model.Next;
import io.descoped.dc.api.model.Part;
import io.descoped.dc.api.model.ProcessStep;
import io.descoped.dc.api.model.Query;
import io.descoped.dc.api.model.Request;
import io.descoped.dc.api.model.ResponseBody;
import io.descoped.dc.api.model.Retry;
import io.descoped.dc.api.model.Sign;
import io.descoped.dc.api.model.Specification;
import io.descoped.dc.api.model.Start;
import io.descoped.dc.api.model.StatusRange;
import io.descoped.dc.api.model.Stop;
import io.descoped.dc.api.model.Store;
import io.descoped.dc.api.model.StreamFormat;
import io.descoped.dc.api.model.StreamItems;
import io.descoped.dc.api.model.Template;
import io.descoped.dc.api.model.Text;
import io.descoped.dc.api.model.Value;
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
        Map<String, Value> variables = new LinkedHashMap<>();
        variables.put("baseURL", new Template("https://example.org/api"));
        variables.put(FIRST_PAGE, new Expression("1 + 0"));
        variables.put(TOKEN, null);
        variables.put("pageSize", new Literal(20L));
        variables.put("below", new Literal(Long.MIN_VALUE));
        variables.put("verbose", new Literal(true));
        Map<String, Function> functions = new LinkedHashMap<>();
        for (Function function : List.of(grant(), loop(), until(), page(), download(), upload(), remove())) {
            functions.put(function.id(), function);
        }
        return new Specification("EVERY-KIND", "Every \"kind\", \\ and ${a}", "every-kind",
                Map.of("Accept", List.of(new Template("application/json"), new Expression("accept"))), variables,
                "client-certs", List.of(new JwtIdentity(GRANT, "jwt-certs", new Expression("clientId"),
                new Template("https://example.org/"), new Template("read write"), new Literal(30L),
                Map.of("resource", new Template("https://example.org/resource")))), List.of(), functions, GRANT);
    }

    private static Request grant() {
        return new Request(GRANT, Method.POST, new Template("${baseURL}/token"), null, Map.of(),
                new Form(new Template("grant_type=jwt&assertion=${JWT}"), new Sign(GRANT, "JWT")), null,
                List.of(), List.of(new Call("loop", Map.of("accessToken", jq(".access_token")), List.of())));
    }

    // a feed of every request line, whose start is a value and whose pages stop by a comparison
    private static Feed loop() {
        return new Feed("loop", new Template("${baseURL}/items?page=${fromPage}"), null,
                Map.of("Authorization", List.of(new Template("Bearer ${token}"))),
                new Retry(503, Duration.ofSeconds(1)),
                List.of(new Accept(List.of(new StatusRange(200, 200), new StatusRange(404, 404)), null)),
                Start.of(FROM_PAGE, new Expression(FIRST_PAGE)),
                List.of(new Call(PAGE, Map.of(), List.of(TOKEN))),
                new Next(FROM_PAGE, new Eval(jq(".page"), PAGE, new Expression("page + 1"))),
                new Stop(jq(".page"), Comparison.GREATER_OR_EQUAL, jq(".pages")));
    }

    // a feed whose start is a request and whose pages end only when next gives nothing
    private static Feed until() {
        return new Feed("until", new Expression("cursorURL"), null, Map.of(), null, List.of(),
                Start.get("cursorURL", new Template("${baseURL}/first"), jq(".next")),
                List.of(new Items(jq(".items[]"), jq(".id"), Map.of(), List.of(new Store(new Template("entry"),
                        Map.of())))), new Next("cursorURL", jq(".next")), null);
    }

    private static Request page() {
        Map<String, Query> arguments = new LinkedHashMap<>();
        arguments.put("body", new ResponseBody());
        arguments.put("sum", new Eval(new LanguageQuery("jq", ".x | $v + $w", null, bindings()), "x",
                new Expression("x + 1")));
        arguments.put("one", new Eval(null, null, new Expression("1")));
        Items items = new Items(jq(".items[]"), new LanguageQuery("regex", "[0-9]+", jq(".id"), Map.of()),
                Map.of("name", jq(".name")), List.of(
                new Store(new Template("entry"), Map.of(ID, new Expression("position"))),
                new Store(new Template("file-${id}"), Map.of()),
                new Store(new Template("true"), Map.of("count", new Literal(-7L))),
                new Store(new Literal(false), Map.of()),
                new Each(jq(".parts[]"), List.of(new Call("part", arguments, List.of(TOKEN, ID)))),
                new ProcessStep("processor", List.of("one", "two"))));
        return new Request(PAGE, Method.GET, new Template("${baseURL}/items?page=${fromPage}"), null,
                Map.of("Authorization", List.of(new Template("Bearer ${token}"))), null, null,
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
        return new Request("download", Method.GET, new Expression("downloadURL"), null, Map.of(), null,
                new Retry(503, Duration.ofSeconds(15)), List.of(), List.of(
                new Items(new StreamItems(StreamFormat.JSON), jq(".id"), Map.of(), List.of(
                        new Store(new Expression("'file-' + position"), Map.of()))),
                new Items(new StreamItems(StreamFormat.XML), new LanguageQuery("xpath", "/entry/@id", null,
                        Map.of()), Map.of(), List.of(new Store(new Template("entry"), Map.of())))));
    }

    private static Request upload() {
        return new Request("upload", Method.PUT, new Template("${baseURL}/upload"), null, Map.of(),
                new Multipart(List.of(new Part("file", new Template("a.txt"), new Template("content"), "UTF-8"),
                        new Part("note", null, new Expression("note"), null))),
                new Retry(429, Duration.ofMillis(1500)), List.of(), List.of());
    }

    private static Request remove() {
        return new Request("remove", Method.DELETE, new Template("${baseURL}/items"), null, Map.of(),
                new Text(new Template("{\"all\": true}"), null), new Retry(503, Duration.ofHours(2)), List.of(),
                List.of());
    }

    private static LanguageQuery jq(String text) {
        return new LanguageQuery("jq", text, null, Map.of());
    }
}
