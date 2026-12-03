package io.descoped.dc.core;

import io.descoped.dc.api.Specification;
import io.descoped.dc.api.content.ContentStore;
import io.descoped.dc.api.content.ContentStoreInitializer;
import io.descoped.dc.api.node.builder.SpecificationBuilder;
import io.descoped.dc.api.node.builder.SpecificationContextBuilder;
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
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static io.descoped.dc.api.Builders.addContent;
import static io.descoped.dc.api.Builders.context;
import static io.descoped.dc.api.Builders.eval;
import static io.descoped.dc.api.Builders.execute;
import static io.descoped.dc.api.Builders.get;
import static io.descoped.dc.api.Builders.jqpath;
import static io.descoped.dc.api.Builders.parallel;
import static io.descoped.dc.api.Builders.publish;
import static io.descoped.dc.api.Builders.sequence;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/*
 * A header the specification declares in its context is a template, filled at each request in the request's scope, as
 * a header of the request itself is: a variable that changes gives each request its value, a header without ${...} is
 * sent as written, a null fails the step before the request, and a secret header's value is masked where a request is
 * shown. A header of the request of the same name is sent too, after the specification's. The headers given to the
 * worker are values, sent as written, and only when the specification has none. Before, the specification's headers
 * were sent as written. Run offline against the made-up recording recorded/headers.
 */
@ExtendWith(TestServerExtension.class)
class SpecificationHeadersTest {

    static final String RECORDING = "headers";
    static final String ORIGIN = "https://api.example.test";
    static final String TOPIC = "headers";
    static final String START = "start";
    static final String ITEM = "item";
    static final String POSITION = "${position}";
    static final String SECRET = "s3cr3t";
    static final String AUTHORIZATION = "Authorization";
    static final String BEARER = "Bearer ${ENV.token}";
    static final String WORKER_HEADER = "x-worker";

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
        configuration.put("spec.token", SECRET);
        return configuration;
    }

    ContentStore store() {
        return ProviderConfigurator.configure(ContentStoreInitializer.class, "rawdata", configuration());
    }

    Worker.WorkerBuilder worker(SpecificationBuilder specification, ContentStore contentStore) {
        return Worker.newBuilder()
                .specification(specification)
                .configuration(configuration())
                .contentStore(contentStore)
                .keepContentStoreOpenOnWorkerCompletion(true);
    }

    // start, then the item function twice, with v one and then two; each item request publishes its one item
    static SpecificationBuilder twoItems(SpecificationContextBuilder context) {
        return Specification.start("HEADERS", "the specification's headers", START)
                .configure(context.topic(TOPIC).variable("v", START))
                .function(get(START).url(ORIGIN + "/start")
                        .pipe(execute(ITEM).inputVariable("v", eval("${'one'}")))
                        .pipe(execute(ITEM).inputVariable("v", eval("${'two'}"))))
                .function(get(ITEM).url(ORIGIN + "/item/${v}")
                        .header("x-both", "node")
                        .pipe(sequence(jqpath(".items[]")).expected(jqpath(".id")))
                        .pipe(parallel(jqpath(".items[]"))
                                .variable("position", jqpath(".id"))
                                .pipe(addContent(POSITION, "entry"))
                                .pipe(publish(POSITION))));
    }

    static List<String> manifests(ContentStore contentStore) throws InterruptedException {
        return StreamSnapshot.read(contentStore, TOPIC).lines().filter(line -> line.startsWith("  manifest ")).toList();
    }

    // the messages of a failure and of its causes
    static List<String> messages(Throwable failure) {
        List<String> messages = new ArrayList<>();
        for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
            messages.add(String.valueOf(cause.getMessage()));
        }
        return messages;
    }

    // each request fills the template with its own v; the literal header is sent as written; the request's own x-both
    // is sent after the specification's; the secret header is masked in the manifest
    @Test
    @Timeout(60)
    void thatASpecificationHeaderIsFilledAtEachRequest() throws Exception {
        try (ContentStore contentStore = store()) {
            worker(twoItems(context()
                    .header("accept", "application/json")
                    .header("x-v", "v-${v}")
                    .header("x-both", "spec-${v}")
                    .header(AUTHORIZATION, BEARER)), contentStore).build().run();

            assertEquals(List.of("GET /start", "GET /item/one", "GET /item/two"), RecordedSource.requests(RECORDING));
            List<String> manifests = manifests(contentStore);
            assertEquals(2, manifests.size(), manifests::toString);
            for (String manifest : manifests) {
                assertTrue(manifest.contains("\"accept\":\"application/json\""), manifest);
                assertTrue(manifest.contains("\"" + AUTHORIZATION + "\":\"****\""), manifest);
                assertFalse(manifest.contains(SECRET), manifest);
            }
            assertTrue(manifests.getFirst().contains("\"x-v\":\"v-one\""), manifests::getFirst);
            assertTrue(manifests.getFirst().contains("\"x-both\":\"spec-one,node\""), manifests::getFirst);
            assertTrue(manifests.get(1).contains("\"x-v\":\"v-two\""), () -> manifests.get(1));
            assertTrue(manifests.get(1).contains("\"x-both\":\"spec-two,node\""), () -> manifests.get(1));
        }
    }

    // a null fails the step before its request, and the message shows neither the token before it nor any value
    @Test
    @Timeout(60)
    void thatANullInASpecificationHeaderFailsBeforeTheRequest() throws Exception {
        try (ContentStore contentStore = store()) {
            Worker worker = worker(twoItems(context().header(AUTHORIZATION, BEARER + "${ENV.absent}")), contentStore)
                    .build();

            RuntimeException failure = assertThrows(RuntimeException.class, worker::run);

            Throwable cause = failure;
            while (cause != null && !(cause instanceof EvaluationException)) {
                cause = cause.getCause();
            }
            assertNotNull(cause, failure::toString);
            assertEquals("The expression ${ENV.absent} in the specification's headers[Authorization] is null: a null"
                    + " cannot be written into a text", cause.getMessage());
            assertTrue(messages(failure).stream().noneMatch(message -> message.contains(SECRET)), messages(failure)::toString);
            assertEquals(List.of(), RecordedSource.requests(RECORDING));
        }
    }

    // a request the source refuses fails the run with the request's headers in the message, the secret one masked
    @Test
    @Timeout(60)
    void thatTheValueOfASecretSpecificationHeaderIsInNoMessage() throws Exception {
        try (ContentStore contentStore = store()) {
            Worker worker = worker(Specification.start("HEADERS", "the specification's headers", START)
                    .configure(context().topic(TOPIC).header(AUTHORIZATION, BEARER))
                    .function(get(START).url(ORIGIN + "/refused")), contentStore).build();

            RuntimeException failure = assertThrows(RuntimeException.class, worker::run);

            List<String> messages = messages(failure);
            assertTrue(messages.stream().anyMatch(message -> message.contains(AUTHORIZATION + ": ****")), messages::toString);
            assertTrue(messages.stream().noneMatch(message -> message.contains(SECRET)), messages::toString);
            assertEquals(List.of("GET /refused", "GET /refused", "GET /refused"), RecordedSource.requests(RECORDING));
        }
    }

    // the worker's header is a value, sent as written, ${...} too, when the specification has no header
    @Test
    @Timeout(60)
    void thatAHeaderGivenToTheWorkerIsSentAsWritten() throws Exception {
        try (ContentStore contentStore = store()) {
            worker(twoItems(context()), contentStore).header(WORKER_HEADER, "w-${v}").build().run();

            List<String> manifests = manifests(contentStore);
            assertEquals(2, manifests.size(), manifests::toString);
            assertTrue(manifests.stream().allMatch(line -> line.contains("\"" + WORKER_HEADER + "\":\"w-${v}\"")), manifests::toString);
        }
    }

    // the specification's headers and the worker's are not merged: with the specification's, the worker's is not sent
    @Test
    @Timeout(60)
    void thatAHeaderGivenToTheWorkerIsNotSentBesideTheSpecifications() throws Exception {
        try (ContentStore contentStore = store()) {
            worker(twoItems(context().header("x-v", "v-${v}")), contentStore).header(WORKER_HEADER, "w").build().run();

            List<String> manifests = manifests(contentStore);
            assertEquals(2, manifests.size(), manifests::toString);
            assertTrue(manifests.stream().noneMatch(line -> line.contains(WORKER_HEADER)), manifests::toString);
            assertTrue(manifests.getFirst().contains("\"x-v\":\"v-one\""), manifests::getFirst);
        }
    }
}
