package io.descoped.dc.core;

import io.descoped.dc.api.Specification;
import io.descoped.dc.api.content.ContentStore;
import io.descoped.dc.api.content.ContentStoreInitializer;
import io.descoped.dc.api.node.builder.SpecificationBuilder;
import io.descoped.dc.core.executor.Worker;
import io.descoped.dc.dsl.model.ReadResult;
import io.descoped.dc.dsl.model.SpecificationReader;
import io.descoped.dc.test.recorded.RecordedSource;
import io.descoped.dc.test.server.TestServer;
import io.descoped.dc.test.server.TestServerExtension;
import io.descoped.dc.test.stream.StreamSnapshot;
import io.descoped.service.provider.api.ProviderConfigurator;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import javax.inject.Inject;
import java.util.List;
import java.util.Map;

import static io.descoped.dc.api.Builders.addContent;
import static io.descoped.dc.api.Builders.context;
import static io.descoped.dc.api.Builders.eval;
import static io.descoped.dc.api.Builders.execute;
import static io.descoped.dc.api.Builders.get;
import static io.descoped.dc.api.Builders.jqpath;
import static io.descoped.dc.api.Builders.nextPage;
import static io.descoped.dc.api.Builders.paginate;
import static io.descoped.dc.api.Builders.parallel;
import static io.descoped.dc.api.Builders.publish;
import static io.descoped.dc.api.Builders.sequence;
import static io.descoped.dc.api.Builders.whenVariableIsNull;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/*
 * Pins (plan row 0.5a) on the code as it is, run offline against the made-up recording recorded/pins:
 * - which expression method each call site uses (ExpressionPinsTest in api pins the methods themselves): the URL,
 *   a function's header and a content key replace every ${} and keep the text around it; a position, in addContent
 *   and in publish, keeps only the value of the first ${}; a null value in a template fails the step (before, it was
 *   the text "null", and the URL below had ?q=${ENV.absent} and asked /items/1-2?q=null: TemplateNullTest); a
 *   query's text is no longer a template (CompiledQueriesTest); a header of the specification's context is a
 *   template too (before, it was sent as written, ${a}-${a}: SpecificationHeadersTest) (the manifest records the
 *   headers as sent);
 * - how variables overlay (N4): the specification's variables, evaluated when the run starts, are the variables of the
 *   run's first context, and a value a node's context has wins over them, at every node and at the start of a
 *   paginate too, which no longer lays the specification's variables over its context;
 * - the limit of a specification's text, which limits the run.
 */
@ExtendWith(TestServerExtension.class)
class ExpressionCallSitePinsTest {

    static final String RECORDING = "pins";

    @Inject
    TestServer testServer;

    Map<String, String> configuration(String recording) {
        return Map.of(
                "content.stream.connector", "rawdata",
                "rawdata.client.provider", "memory",
                "data.collector.http.hostMapping", RecordedSource.hostMapping(testServer, "https://api.example.test", recording));
    }

    String run(SpecificationBuilder specification, String topic) throws Exception {
        RecordedSource.reset(RECORDING);
        Map<String, String> configuration = configuration(RECORDING);
        try (ContentStore contentStore = ProviderConfigurator.configure(ContentStoreInitializer.class, "rawdata", configuration)) {
            Worker.newBuilder()
                    .specification(specification)
                    .configuration(configuration)
                    .contentStore(contentStore)
                    .keepContentStoreOpenOnWorkerCompletion(true)
                    .build()
                    .run();
            return topic == null ? "" : StreamSnapshot.read(contentStore, topic);
        }
    }

    static List<String> lines(String snapshot, String prefix) {
        return snapshot.lines().filter(line -> line.startsWith(prefix)).toList();
    }

    @Test
    void thatEachCallSiteUsesItsExpressionMethod() throws Exception {
        String snapshot = run(Specification.start("PINS", "call sites", "items")
                .configure(context()
                        .topic("pins")
                        .header("x-pin", "${a}-${a}")
                        .variable("a", "A")
                        .variable("first", "1")
                        .variable("second", "2"))
                .function(get("items")
                        .url("https://api.example.test/items/${first}-${second}")
                        .header("x-node", "${a}-${a}")
                        .pipe(sequence(jqpath(".items[]")).expected(jqpath(".id")))
                        .pipe(parallel(jqpath(".items[]"))
                                .variable("position", jqpath(".id"))
                                .pipe(addContent("p-${position}", "key-${a}"))
                                .pipe(publish("p-${position}")))), "pins");

        assertEquals(List.of("GET /items/1-2"), RecordedSource.requests(RECORDING),
                "the URL: every ${} replaced");
        assertEquals(List.of("position 1001", "position 1002"), lines(snapshot, "position "),
                "addContent and publish: the value of the first ${} only, the p- dropped");
        assertEquals(2, lines(snapshot, "  content key-A ").size(), "the content key: every ${} replaced, text kept");
        List<String> manifests = lines(snapshot, "  manifest ");
        assertEquals(2, manifests.size());
        assertTrue(manifests.stream().allMatch(line -> line.contains("\"x-node\":\"A-A\"")),
                () -> "a function's header: every ${} replaced, text kept: " + manifests.getFirst());
        assertTrue(manifests.stream().allMatch(line -> line.contains("\"x-pin\":\"A-A\"")),
                () -> "a specification's header: every ${} replaced, text kept: " + manifests.getFirst());
    }

    // at a node the context wins: the input variable of the execute, not the specification's value
    @Test
    void thatAtANodeTheContextWinsOverTheSpecification() throws Exception {
        run(Specification.start("PINS", "join", "start")
                .configure(context().topic("pins").variable("v", "spec"))
                .function(get("start").url("https://api.example.test/start")
                        .pipe(execute("target").inputVariable("v", eval("${'input'}"))))
                .function(get("target").url("https://api.example.test/join/${v}")), null);
        assertEquals(List.of("GET /start", "GET /join/input"), RecordedSource.requests(RECORDING));
    }

    // at the start of a paginate the context wins too: the input variable of the execute, not the specification's
    // value (before, the paginate's start laid the specification's evaluated variables over its context, and the
    // request was /merge/spec)
    @Test
    void thatAtAPaginateStartTheContextWins() throws Exception {
        run(Specification.start("PINS", "merge", "start")
                .configure(context().topic("pins").variable("v", "spec"))
                .function(get("start").url("https://api.example.test/start")
                        .pipe(execute("loop").inputVariable("v", eval("${'input'}"))))
                .function(paginate("loop")
                        .variable("fromPage", "0")
                        .iterate(execute("page"))
                        .until(whenVariableIsNull("next")))
                .function(get("page")
                        .url("https://api.example.test/merge/${v}")
                        .pipe(nextPage().output("next", jqpath(".next")))
                        .returnVariables("next")), null);
        assertEquals(List.of("GET /start", "GET /merge/input"), RecordedSource.requests(RECORDING));
    }

    // the limit of a specification's text limits the run as stopAtNumberOfIterations does: sample-items' pages hold 2,
    // 1 and 0 entries, and 3 ends the stream before the first entry of page 1. The text is RecordedSourceTest's
    // specification with a limit
    @Test
    void thatTheLimitOfTheTextLimitsTheRun() throws Exception {
        ReadResult read = SpecificationReader.read("sample-items.dc", """
                specification SAMPLE-ITEMS "items" {
                  topic "sample-items"
                  limit 3 entries
                  header accept = "application/json"

                  var nextPage = ${cast.toLong(contentStream.lastOrInitialPagePosition(-1)) + 1}

                  paginate loop {
                    cursor fromPage = nextPage
                    until nextPage is null
                    read-ahead 5
                    keep-pages
                    call page()
                  }

                  get page "https://api.example.test/api/items?page=${fromPage}&size=2" {
                    accept 200
                    items jq '.items[]' key jq '.id' {
                      store item
                    }
                    next nextPage = jq '.page.number' as currentPage | ${cast.toLong(currentPage) + 1}
                  }
                }
                """);
        assertEquals(List.of(), read.diagnostics());
        RecordedSource.reset(RecordedSourceTest.RECORDING);
        Map<String, String> configuration = configuration(RecordedSourceTest.RECORDING);
        try (ContentStore contentStore = ProviderConfigurator.configure(ContentStoreInitializer.class, "rawdata", configuration)) {
            Worker.newBuilder()
                    .specification(read.specification())
                    .configuration(configuration)
                    .contentStore(contentStore)
                    .keepContentStoreOpenOnWorkerCompletion(true)
                    .build()
                    .run();
            assertEquals(List.of("position 1001", "position 1002"), lines(StreamSnapshot.read(contentStore, "sample-items"), "position "));
        }
    }
}
