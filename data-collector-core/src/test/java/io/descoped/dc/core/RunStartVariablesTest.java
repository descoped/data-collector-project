package io.descoped.dc.core;

import io.descoped.dc.api.Specification;
import io.descoped.dc.api.content.ContentStore;
import io.descoped.dc.api.content.ContentStoreInitializer;
import io.descoped.dc.api.node.builder.GetBuilder;
import io.descoped.dc.api.node.builder.SpecificationBuilder;
import io.descoped.dc.api.util.CommonUtils;
import io.descoped.dc.core.el.EvaluationException;
import io.descoped.dc.core.executor.Worker;
import io.descoped.dc.test.recorded.RecordedSource;
import io.descoped.dc.test.server.TestServer;
import io.descoped.dc.test.server.TestServerExtension;
import io.descoped.dc.test.stream.StreamSnapshot;
import io.descoped.service.provider.api.ProviderConfigurator;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.extension.ExtendWith;

import javax.inject.Inject;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static io.descoped.dc.api.Builders.addContent;
import static io.descoped.dc.api.Builders.context;
import static io.descoped.dc.api.Builders.execute;
import static io.descoped.dc.api.Builders.get;
import static io.descoped.dc.api.Builders.jqpath;
import static io.descoped.dc.api.Builders.paginate;
import static io.descoped.dc.api.Builders.parallel;
import static io.descoped.dc.api.Builders.publish;
import static io.descoped.dc.api.Builders.sequence;
import static io.descoped.dc.api.Builders.whenVariableIsNull;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/*
 * The specification's variables are evaluated once, when the run starts, in the written order, and the evaluated
 * values are the variables of the run's first context; a variable given to the worker is a value that is never
 * evaluated and wins over the specification's. Run offline against the made-up recording recorded/variables.
 */
@ExtendWith(TestServerExtension.class)
class RunStartVariablesTest {

    static final String RECORDING = "variables";
    static final String ORIGIN = "https://api.example.test";
    static final String TOPIC = "variables";
    static final String ITEMS = ".items[]";
    static final String POSITION = "position";
    static final String POSITION_EXPRESSION = "${position}";
    static final String START = "start";

    @Inject
    TestServer testServer;

    @BeforeEach
    void reset() {
        RecordedSource.reset(RECORDING);
    }

    Map<String, String> configuration() {
        Map<String, String> configuration = new LinkedHashMap<>();
        configuration.put("content.stream.connector", "rawdata");
        configuration.put("rawdata.client.provider", "memory");
        configuration.put("data.collector.http.request.napOnRetryInMillis", "0");
        configuration.put("data.collector.http.hostMapping", RecordedSource.hostMapping(testServer, ORIGIN, RECORDING));
        configuration.put("spec.token", "s3cr3t");
        return configuration;
    }

    Worker worker(SpecificationBuilder specification, ContentStore contentStore, Map<String, Object> workerVariables) {
        Worker.WorkerBuilder builder = Worker.newBuilder()
                .specification(specification)
                .configuration(configuration())
                .contentStore(contentStore)
                .keepContentStoreOpenOnWorkerCompletion(true);
        workerVariables.forEach(builder::variable);
        return builder.build();
    }

    ContentStore store() {
        return ProviderConfigurator.configure(ContentStoreInitializer.class, "rawdata", configuration());
    }

    // a GET that publishes each item of its answer at the item's id
    static GetBuilder publishItems(String id, String url) {
        return get(id)
                .url(url)
                .pipe(sequence(jqpath(ITEMS)).expected(jqpath(".id")))
                .pipe(parallel(jqpath(ITEMS))
                        .variable(POSITION, jqpath(".id"))
                        .pipe(addContent(POSITION_EXPRESSION, "entry"))
                        .pipe(publish(POSITION_EXPRESSION)));
    }

    // the start function is a GET, before any paginate: its URL has the evaluated values, and b reads a, written
    // before it, as its evaluated value, the number 11 (before, the GET had the raw texts, and only a paginate start
    // evaluated the variables, each over the raw texts of the others)
    @Test
    @Timeout(60)
    void thatAStepBeforeAnyPaginateSeesTheEvaluatedValuesAndALaterVariableReadsAnEarlierOne() throws Exception {
        try (ContentStore contentStore = store()) {
            worker(Specification.start("VARIABLES", "evaluated at the start", START)
                    .configure(context()
                            .topic(TOPIC)
                            .variable("pageSize", "10")
                            .variable("a", "${cast.toLong(pageSize) + 1}")
                            .variable("b", "${a * 2}"))
                    .function(get(START).url(ORIGIN + "/start/${a}/${b}")), contentStore, Map.of()).run();

            assertEquals(List.of("GET /start/11/22"), RecordedSource.requests(RECORDING));
        }
    }

    // the worker's v wins: the specification's v, which would fail, is not evaluated, and the worker's text reaches
    // the request as it is (a request header: a URL cannot carry the braces); the specification's path reads the
    // worker's kind
    @Test
    @Timeout(60)
    void thatAVariableGivenToTheWorkerWinsAndIsNotEvaluated() throws Exception {
        try (ContentStore contentStore = store()) {
            worker(Specification.start("VARIABLES", "worker variables", "items")
                            .configure(context()
                                    .topic(TOPIC)
                                    .variable("v", "${undefinedName}")
                                    .variable("path", "${'items-' + kind}"))
                            .function(publishItems("items", ORIGIN + "/${path}").header("x-v", "${v}")),
                    contentStore, Map.of("v", "${'worker'}", "kind", "w")).run();

            assertEquals(List.of("GET /items-w"), RecordedSource.requests(RECORDING));
            List<String> manifests = StreamSnapshot.read(contentStore, TOPIC).lines()
                    .filter(line -> line.startsWith("  manifest "))
                    .toList();
            assertEquals(2, manifests.size());
            assertTrue(manifests.stream().allMatch(line -> line.contains("\"x-v\":\"${'worker'}\"")),
                    manifests::getFirst);
        }
    }

    // a variable that fails when the run starts fails the run before any request; the message names it and shows no
    // value, also not the value of the variable it reads
    @Test
    @Timeout(60)
    void thatAVariableThatFailsAtTheStartFailsTheRunBeforeAnyRequest() throws Exception {
        try (ContentStore contentStore = store()) {
            Worker worker = worker(Specification.start("VARIABLES", "a failing variable", START)
                    .configure(context()
                            .topic(TOPIC)
                            .variable("secret", "${ENV.token}")
                            .variable("bad", "${secret + undefinedName}"))
                    .function(get(START).url(ORIGIN + "/start/${bad}")), contentStore, Map.of());

            EvaluationException failure = assertThrows(EvaluationException.class, worker::run);

            assertEquals("The specification's variable 'bad' could not be evaluated when the run started",
                    failure.getMessage());
            assertFalse(failure.getMessage().contains("s3cr3t"));
            // the health output shows the failure with its causes
            assertFalse(CommonUtils.captureStackTrace(failure).contains("s3cr3t"));
            assertEquals(List.of(), RecordedSource.requests(RECORDING));
        }
    }

    // a variable that casts a text that is no number: neither the failure nor its causes, which the health output
    // shows, hold the text
    @Test
    @Timeout(60)
    void thatAFailedCastAtTheStartShowsNoValue() throws Exception {
        try (ContentStore contentStore = store()) {
            Worker worker = worker(Specification.start("VARIABLES", "a failing cast", START)
                    .configure(context()
                            .topic(TOPIC)
                            .variable("secret", "${ENV.token}")
                            .variable("bad", "${cast.toLong(secret)}"))
                    .function(get(START).url(ORIGIN + "/start/${bad}")), contentStore, Map.of());

            EvaluationException failure = assertThrows(EvaluationException.class, worker::run);

            assertEquals("The specification's variable 'bad' could not be evaluated when the run started",
                    failure.getMessage());
            assertFalse(CommonUtils.captureStackTrace(failure).contains("s3cr3t"));
            assertTrue(CommonUtils.captureStackTrace(failure).contains("The text is not a number of the type Long"));
            assertEquals(List.of(), RecordedSource.requests(RECORDING));
        }
    }

    // two paginates start in one run, the second after the first published 1001 and 1002: both ask from the resume
    // mark the run started with, as the variable is evaluated once (before, each paginate start evaluated it again, and
    // the second asked from 1002)
    @Test
    @Timeout(60)
    void thatTheVariablesAreEvaluatedOnceWhenTwoPaginatesStart() throws Exception {
        try (ContentStore contentStore = store()) {
            worker(Specification.start("VARIABLES", "two paginates", START)
                    .configure(context()
                            .topic(TOPIC)
                            .variable("from", "${contentStream.lastOrInitialPosition(0)}"))
                    .function(get(START).url(ORIGIN + "/start")
                            .pipe(execute("first"))
                            .pipe(execute("second")))
                    .function(paginate("first")
                            .variable("fromPosition", "${from}")
                            .iterate(execute("first-page"))
                            .until(whenVariableIsNull("next")))
                    .function(publishItems("first-page", ORIGIN + "/first?from=${fromPosition}"))
                    .function(paginate("second")
                            .variable("fromPosition", "${from}")
                            .iterate(execute("second-page"))
                            .until(whenVariableIsNull("next")))
                    .function(get("second-page").url(ORIGIN + "/second?from=${fromPosition}")), contentStore, Map.of())
                    .run();

            assertEquals(List.of("GET /start", "GET /first?from=0", "GET /second?from=0"),
                    RecordedSource.requests(RECORDING));
        }
    }
}
