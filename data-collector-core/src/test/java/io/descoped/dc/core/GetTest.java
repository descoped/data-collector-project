package io.descoped.dc.core;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import io.descoped.dc.api.Processor;
import io.descoped.dc.api.Specification;
import io.descoped.dc.api.content.ContentStore;
import io.descoped.dc.api.content.ContentStoreInitializer;
import io.descoped.dc.api.context.ExecutionContext;
import io.descoped.dc.api.http.BodyHandler;
import io.descoped.dc.api.http.Headers;
import io.descoped.dc.api.http.Response;
import io.descoped.dc.api.plan.PlanStep;
import io.descoped.dc.api.node.builder.SpecificationBuilder;
import io.descoped.dc.api.util.JsonParser;
import io.descoped.dc.core.executor.Executor;
import io.descoped.dc.core.executor.ProcessorRegistry;
import io.descoped.dc.core.executor.Worker;
import io.descoped.dc.core.handler.Queries;
import io.descoped.dc.core.metrics.MetricSamples;
import io.descoped.dc.test.plan.PlanSteps;
import io.descoped.dc.test.server.TestServer;
import io.descoped.dc.test.server.TestServerExtension;
import io.descoped.service.provider.api.ProviderConfigurator;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import javax.inject.Inject;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletionException;
import java.util.concurrent.TimeUnit;

import static io.descoped.dc.api.Builders.addContent;
import static io.descoped.dc.api.Builders.bodyContains;
import static io.descoped.dc.api.Builders.console;
import static io.descoped.dc.api.Builders.context;
import static io.descoped.dc.api.Builders.execute;
import static io.descoped.dc.api.Builders.get;
import static io.descoped.dc.api.Builders.nextPage;
import static io.descoped.dc.api.Builders.paginate;
import static io.descoped.dc.api.Builders.parallel;
import static io.descoped.dc.api.Builders.process;
import static io.descoped.dc.api.Builders.publish;
import static io.descoped.dc.api.Builders.regex;
import static io.descoped.dc.api.Builders.sequence;
import static io.descoped.dc.api.Builders.status;
import static io.descoped.dc.api.Builders.statusCode;
import static io.descoped.dc.api.Builders.whenVariableIsNull;
import static io.descoped.dc.api.Builders.xpath;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

@ExtendWith(TestServerExtension.class)
class GetTest {

    static final Logger LOG = LoggerFactory.getLogger(GetTest.class);

    final String xml =
            "<?xml version=\"1.0\"?>" +
                    "<feed>" +
                    "    <entry>" +
                    "        <id>1</id>" +
                    "    </entry>" +
                    "    <entry>" +
                    "        <id>2</id>" +
                    "    </entry>" +
                    "    <entry>" +
                    "        <id>3</id>" +
                    "    </entry>" +
                    "</feed>";

    @Inject
    TestServer testServer;

    @AfterAll
    static void afterAll() {
        System.out.printf("%s%n", MetricSamples.text());
    }

    @Test
    void thatGetConsumesAndProcessTheEndpoint() {
        ExecutionContext output = Worker.newBuilder()
                .specification(Specification.start("test", "getList", "list")
                        .function(get("list")
                                .url(testServer.testURL("/api/events?position=${fromPosition}&pageSize=10"))
                                .pipe(process(ReturnNextPagePosition.class)
                                        .output("nextPosition")
                                )
                        ))
                .processor(ReturnNextPagePosition.class)
                .variable("fromPosition", 1)
                .build()
                .run();

        assertNotNull(output);
        assertEquals(11L, output.variables().get("nextPosition"));
    }

    @Test
    void thatGetSequenceAndParallelRespectsExpectedPositionsAndParallelRun() {
        ExecutionContext output = Worker.newBuilder()
                .specification(Specification.start("test", "getPage", "page")
                        .function(get("page")
                                .url(testServer.testURL("/api/events?position=${fromPosition}&pageSize=10"))
                                .pipe(sequence(xpath("/feed/entry"))
                                        .expected(xpath("/entry/id"))
                                )
                                .pipe(parallel(xpath("/feed/entry"))
                                        .variable("position", xpath("/entry/id"))
                                        .pipe(execute("event-doc")
                                                .inputVariable("eventId", xpath("/entry/event-id"))
                                        )
                                        .pipe(publish("${position}"))
                                ))
                        .function(get("event-doc")
                                .url(testServer.testURL("/api/events/${eventId}?type=event"))
                        )
                )
                .configuration(Map.of("content.stream.connector", "discarding"))
                .header("Accept", "application/xml")
                .variable("fromPosition", 1)
                .build()
                .run();

        assertNotNull(output);
    }

    @Test
    void thatGetEmptyFeed() {
        ExecutionContext output = Worker.newBuilder()
                .specification(Specification.start("test", "getPage", "loop")
                        .function(paginate("loop")
                                .variable("fromPosition", "${nextPosition}")
                                .addPageContent("fromPosition")
                                .iterate(execute("feed"))
                                .prefetchThreshold(150)
                                .until(whenVariableIsNull("nextPosition"))
                        )
                        .function(get("feed")
                                .url(testServer.testURL("/api/events?position=${fromPosition}&pageSize=0"))
                                .pipe(sequence(xpath("/feed/entry"))
                                        .expected(xpath("/entry/id"))
                                )
                        )
                )
                .configuration(Map.of("content.stream.connector", "discarding"))
                //.configuration(Map.of("content.stream.connector", "rawdata", "rawdata.client.provider", "memory"))
                .header("Accept", "application/xml")
                .variable("fromPosition", 1)
                .build()
                .run();

        assertNotNull(output);
    }

    @Test
    void thatGetEmptyFeedWithRequestTimeoutSetToZero() {
        Worker worker = Worker.newBuilder()
                .specification(Specification.start("test", "getPage", "loop")
                        .function(paginate("loop")
                                .variable("fromPosition", "${nextPosition}")
                                .addPageContent("fromPosition")
                                .iterate(execute("feed"))
                                .prefetchThreshold(150)
                                .until(whenVariableIsNull("nextPosition"))
                        )
                        .function(get("feed")
                                .url(testServer.testURL("/api/events?position=${fromPosition}&pageSize=0"))
                                .pipe(sequence(xpath("/feed/entry"))
                                        .expected(xpath("/entry/id"))
                                )
                        )
                )
                .configuration(Map.of("content.stream.connector", "discarding", "data.collector.http.request.timeout.seconds", "0"))
                .header("Accept", "application/xml")
                .variable("fromPosition", 1)
                .build();
        assertThrows(CompletionException.class, worker::run);
    }

    @Test
    void thatGetConsumesAndValidateCustom404Error() {
        final SpecificationBuilder specificationBuilder = Specification.start("test", "getPage", "page")
                .function(get("page")
                        .url(testServer.testURL("/api/events?position=${fromPosition}&pageSize=10"))
                        .pipe(sequence(xpath("/feed/entry"))
                                .expected(xpath("/entry/id"))
                        )
                        .pipe(parallel(xpath("/feed/entry"))
                                .variable("position", xpath("/entry/id"))
                                .pipe(execute("event-doc")
                                        .inputVariable("eventId", xpath("/entry/event-id"))
                                )
                                .pipe(publish("${position}"))
                                .pipe(addContent("${position}", "entry"))
                        ))
                .function(get("event-doc")
                        .url(testServer.testURL("/api/events/${eventId}?type=event&404withResponseError"))
                        // TODO fix incomplete impl
                        .validate(status()
                                .success(200)
                                .success(404, bodyContains(xpath("/feil/kode"), "SM-002")))
                        .pipe(addContent("${position}", "event-doc-error"))
                );




        ExecutionContext output = Worker.newBuilder()
                .specification(specificationBuilder
                )
                .configuration(Map.of("content.stream.connector", "discarding"))
                .header("Accept", "application/xml")
                .variable("fromPosition", 1)
                .build()
                .run();

        assertNotNull(output);
    }


    // replicate freg bulk uttrekk wait for false positive status code
    @Test
    void thatGetConsumesAndWaitUntilFalsePositiveOnCustom404Error() {
        final SpecificationBuilder specification = Specification.start("test", "getPage", "page")
                .function(get("page")
                        .url(testServer.testURL("/api/events?position=${fromPosition}&pageSize=10&retries=2"))
                        .retryWhile(statusCode().is(404, TimeUnit.SECONDS, 1)
                                //.bodyContains(regex(jqpath(".feilmelding"), "^(Batch med id=\\d+ er enda ikke klar)$"))
                        )
                        .validate(status().success(200))
                        .pipe(sequence(xpath("/feed/entry"))
                                .expected(xpath("/entry/id"))
                        )
                        .pipe(parallel(xpath("/feed/entry"))
                                .variable("position", xpath("/entry/id"))
                                .pipe(addContent("${position}", "entry"))
                                .pipe(publish("${position}"))
                        ));

        String json = JsonParser.createJsonParser().toPrettyJSON(specification);
        SpecificationBuilder deserializedSpecification = Specification.deserialize(json);
        assertEquals(specification.end(), deserializedSpecification.end());

        ExecutionContext output = Worker.newBuilder()
                .specification(specification
                )
                .configuration(Map.of("content.stream.connector", "discarding"))
                .header("Accept", "application/xml")
                .variable("fromPosition", 1)
                .build()
                .run();

        assertNotNull(output);
    }

    @Test
    void thatPaginateHandlePages() {
        SpecificationBuilder specificationBuilder = Specification.start("test", "getPage", "page-loop")
                .configure(context()
                        .topic("topic")
                        .header("accept", "application/xml")
                        .variable("baseURL", testServer.testURL(""))
                        .variable("nextPosition", "${contentStream.lastOrInitialPosition(1)}")
                )
                .function(paginate("page-loop")
                        .variable("fromPosition", "${nextPosition}")
                        .addPageContent("fromPosition")
                        .iterate(execute("page"))
                        .prefetchThreshold(5)
                        .until(whenVariableIsNull("nextPosition"))
                )
                .function(get("page")
                        .url("${baseURL}/api/events?position=${fromPosition}&pageSize=10")
                        .validate(status().successRange(200, 299).failRange(300, 599))
                        .pipe(sequence(xpath("/feed/entry"))
                                .expected(xpath("/entry/id"))
                        )
                        .pipe(nextPage()
                                        .output("nextPosition", regex(xpath("/feed/link[@rel=\"next\"]/@href"), "(?<=[?&]position=)[^&]*"))
                                //.output("nextPosition", eval(xpath("/feed/entry[last()]/id"), "result", "${cast.toLong(result) + 1}"))
                        )
                        .pipe(parallel(xpath("/feed/entry"))
                                .variable("position", xpath("/entry/id"))
                                .pipe(addContent("${position}", "entry"))
                                .pipe(execute("event-doc")
                                        .inputVariable("eventId", xpath("/entry/event-id"))
                                )
                                .pipe(publish("${position}"))
                        )
                        .returnVariables("nextPosition")
                )
                .function(get("event-doc")
                        .url("${baseURL}/api/events/${eventId}?type=event")
                        .pipe(addContent("${position}", "event-doc"))
                );

        Map<String, String> configurationMap = Map.of("content.stream.connector", "rawdata", "rawdata.client.provider", "memory");
        ContentStore contentStore = ProviderConfigurator.configure(ContentStoreInitializer.class, configurationMap.get("content.stream.connector"), configurationMap);

        Worker.WorkerBuilder worker = Worker.newBuilder()
                .specification(specificationBuilder)
                .configuration(Map.of("content.stream.connector", "rawdata", "rawdata.client.provider", "memory"))
                .contentStore(contentStore)
                .keepContentStoreOpenOnWorkerCompletion(true);

        ExecutionContext output = worker.stopAtNumberOfIterations(5).build().run();
        assertNotNull(output);

        Worker worker2 = worker.build();
        worker2.resetMaxNumberOfIterations();
        ExecutionContext output2 = worker2.run();
        assertNotNull(output2);

        contentStore.close();
    }

    @Test
    void thatPaginateHandlePagesWithCommitBufferThreshold() {
        SpecificationBuilder specificationBuilder = Specification.start("test", "getPage", "page-loop")
                .configure(context()
                        .topic("topic")
                        .header("accept", "application/xml")
                        .variable("baseURL", testServer.testURL(""))
                        .variable("nextPosition", "${contentStream.lastOrInitialPosition(1)}")
                )
                .function(paginate("page-loop")
                        .variable("fromPosition", "${nextPosition}")
                        .addPageContent("fromPosition")
                        .iterate(execute("page"))
                        .prefetchThreshold(15)
                        .until(whenVariableIsNull("nextPosition"))
                )
                .function(get("page")
                        .url("${baseURL}/api/events?position=${fromPosition}&pageSize=20&stopAt=101")
                        .validate(status().successRange(200, 299).failRange(300, 599))
                        .pipe(console())
                        .pipe(sequence(xpath("/feed/entry"))
                                .expected(xpath("/entry/id"))
                        )
                        .pipe(nextPage()
                                        .output("nextPosition", regex(xpath("/feed/link[@rel=\"next\"]/@href"), "(?<=[?&]position=)[^&]*"))
                                //.output("nextPosition", eval(xpath("/feed/entry[last()]/id"), "result", "${cast.toLong(result) + 1}"))
                        )
                        .pipe(parallel(xpath("/feed/entry"))
                                .variable("position", xpath("/entry/id"))
                                .pipe(addContent("${position}", "entry"))
                                .pipe(execute("event-doc")
                                        .inputVariable("eventId", xpath("/entry/event-id"))
                                )
                                .pipe(publish("${position}"))
                        )
                        .returnVariables("nextPosition")
                )
                .function(get("event-doc")
                        .url("${baseURL}/api/events/${eventId}?type=event")
                        .pipe(addContent("${position}", "event-doc"))
                );

        ExecutionContext output = Worker.newBuilder()
                .specification(specificationBuilder)
                .configuration(Map.of(
                        "content.stream.connector", "rawdata"
                        , "rawdata.client.provider", "memory"
                        , "data.collector.parallel.queueBuffer.threshold", "5"
                ))
                .variable("fromPosition", 1)
                .stopAtNumberOfIterations(100)
                .build()
                .run();

        assertNotNull(output);
    }

    // the context of a run, with ReturnNextPagePosition registered as a worker registers it, and the response
    static ExecutionContext processInput(String body) {
        ExecutionContext input = ExecutionContext.empty().state(Response.class,
                new MockResponse("http://example.com", new Headers(), 200, body.getBytes()));
        input.services().register(ProcessorRegistry.class, ProcessorRegistry.resolve(
                Set.of(ReturnNextPagePosition.class.getName()), Set.of(ReturnNextPagePosition.class)));
        return input;
    }

    @Test
    void thatProcessorReturnsNextPagePosition() {
        ExecutionContext input = processInput("[{\"id\": \"1\"}, {\"id\": \"2\"}]");

        ExecutionContext output = Executor.execute(PlanSteps.of(process(ReturnNextPagePosition.class).output("nextPosition").build()), input);
        assertNotNull(output);

        assertEquals(3L, output.variables().get("nextPosition"));
    }

    @Test
    void thatProcessorWithoutRequiredOutputFails() {
        ExecutionContext input = processInput("[{\"id\": \"1\"}]");
        PlanStep step = PlanSteps.of(process(ReturnNextPagePosition.class).output("missing").build());

        assertThrows(IllegalStateException.class, () -> Executor.execute(step, input));
    }

    // #57: every required output must be present, and a process without required outputs passes the check
    @Test
    void thatEveryRequiredOutputMustBePresent() {
        ExecutionContext input = processInput("[{\"id\": \"1\"}]");
        PlanStep oneOfTwo = PlanSteps.of(process(ReturnNextPagePosition.class).output("nextPosition").output("missing").build());
        PlanStep none = PlanSteps.of(process(ReturnNextPagePosition.class).build());

        assertThrows(IllegalStateException.class, () -> Executor.execute(oneOfTwo, input));
        assertNotNull(Executor.execute(none, input));
    }

    @Test
    void thatXpathReturnsList() {
        List<?> list = Queries.from(PlanSteps.of(xpath("/feed/entry").build())).evaluateList(xml.getBytes());

        assertEquals(3, list.size());
    }

    @Test
    void thatXpathReturnsItem() {
        List<?> list = Queries.from(PlanSteps.of(xpath("/feed/entry").build())).evaluateList(xml.getBytes());
        List<String> positionsList = list.stream().map(item -> Queries.from(PlanSteps.of(xpath("/entry/id").build())).evaluateStringLiteral(item)).toList();

        assertEquals(3, positionsList.size());
    }

    static class MockResponse implements Response {

        private final String url;
        private final Headers headers;
        private final int statusCode;
        private final byte[] payload;
        private final Response previousResponse;

        public MockResponse(String url, Headers headers, int statusCode, byte[] payload) {
            this.url = url;
            this.headers = headers;
            this.statusCode = statusCode;
            this.payload = payload;
            this.previousResponse = null;
        }

        @Override
        public String url() {
            return url;
        }

        @Override
        public Headers headers() {
            return headers;
        }

        @Override
        public int statusCode() {
            return statusCode;
        }

        @Override
        public byte[] body() {
            return payload;
        }

        @Override
        public <R> Optional<BodyHandler<R>> bodyHandler() {
            return Optional.empty();
        }

        @Override
        public Optional<Response> previousResponse() {
            return Optional.ofNullable(previousResponse);
        }
    }

    static class ReturnNextPagePosition implements Processor {

        @Override
        public ExecutionContext process(ExecutionContext input) {
            Response response = input.state(Response.class);
            String body = new String(response.body());
            ArrayNode nodeList = JsonParser.createJsonParser().fromJson(body, ArrayNode.class);

            JsonNode lastNode = nodeList.get(nodeList.size() - 1);
            long lastPosition = lastNode.get("id").asLong();

            ExecutionContext output = ExecutionContext.empty();
            output.variables().put("nextPosition", lastPosition + 1L);

            return output;
        }
    }

}
