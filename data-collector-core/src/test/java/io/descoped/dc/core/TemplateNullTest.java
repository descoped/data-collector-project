package io.descoped.dc.core;

import io.descoped.dc.api.Specification;
import io.descoped.dc.api.content.ContentStore;
import io.descoped.dc.api.content.ContentStoreInitializer;
import io.descoped.dc.api.node.builder.AddContentBuilder;
import io.descoped.dc.api.node.builder.SpecificationBuilder;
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
import static io.descoped.dc.api.Builders.bodyPublisher;
import static io.descoped.dc.api.Builders.context;
import static io.descoped.dc.api.Builders.get;
import static io.descoped.dc.api.Builders.jqpath;
import static io.descoped.dc.api.Builders.parallel;
import static io.descoped.dc.api.Builders.post;
import static io.descoped.dc.api.Builders.publish;
import static io.descoped.dc.api.Builders.sequence;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

/*
 * An expression of a template that evaluates to null fails the step: the URL, a request header and a body text before
 * the request is sent, a content key and a state value before anything is published. The message names the field and
 * shows the expression, never a value. Before, the null became the text null (?q=null, Bearer null). Run offline
 * against the made-up recording recorded/nulls; ENV.absent is a configuration key that is not set.
 */
@ExtendWith(TestServerExtension.class)
class TemplateNullTest {

    static final String RECORDING = "nulls";
    static final String ORIGIN = "https://api.example.test";
    static final String TOPIC = "nulls";
    static final String START = "start";
    static final String ABSENT = "${ENV.absent}";
    static final String POSITION = "${position}";
    static final String SECRET = "s3cr3t";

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

    static SpecificationBuilder specification() {
        return Specification.start("NULLS", "a null in a template", START).configure(context().topic(TOPIC));
    }

    // runs a specification that must fail, and gives the EvaluationException the failure holds
    EvaluationException failure(SpecificationBuilder specification, ContentStore contentStore) {
        Worker worker = Worker.newBuilder()
                .specification(specification)
                .configuration(configuration())
                .contentStore(contentStore)
                .keepContentStoreOpenOnWorkerCompletion(true)
                .build();
        RuntimeException failure = assertThrows(RuntimeException.class, worker::run);
        Throwable cause = failure;
        while (cause != null && !(cause instanceof EvaluationException)) {
            cause = cause.getCause();
        }
        assertNotNull(cause, () -> "a null in a template fails the step: " + failure);
        assertFalse(String.valueOf(cause.getMessage()).contains(SECRET), cause::getMessage);
        return (EvaluationException) cause;
    }

    ContentStore store() {
        return ProviderConfigurator.configure(ContentStoreInitializer.class, "rawdata", configuration());
    }

    static String message(String expression, String field) {
        return "The expression " + expression + " in " + field + " is null: a null cannot be written into a text";
    }

    // the request /start?q=null is never sent
    @Test
    @Timeout(60)
    void thatANullInTheUrlFailsBeforeTheRequest() throws Exception {
        try (ContentStore contentStore = store()) {
            EvaluationException failure = failure(specification()
                    .function(get(START).url(ORIGIN + "/start?q=" + ABSENT)), contentStore);

            assertEquals(message(ABSENT, "url"), failure.getMessage());
            assertEquals(List.of(), RecordedSource.requests(RECORDING));
        }
    }

    // Bearer null is never sent; the message holds neither the token before the null nor any value
    @Test
    @Timeout(60)
    void thatANullInARequestHeaderFailsBeforeTheRequest() throws Exception {
        try (ContentStore contentStore = store()) {
            EvaluationException failure = failure(specification()
                    .function(get(START).url(ORIGIN + "/start")
                            .header("Authorization", "Bearer ${ENV.token}" + ABSENT)), contentStore);

            assertEquals(message(ABSENT, "headers[Authorization]"), failure.getMessage());
            assertEquals(List.of(), RecordedSource.requests(RECORDING));
        }
    }

    @Test
    @Timeout(60)
    void thatANullInABodyTextFailsBeforeTheRequest() throws Exception {
        try (ContentStore contentStore = store()) {
            EvaluationException failure = failure(specification()
                    .function(post(START).url(ORIGIN + "/start")
                            .data(bodyPublisher().urlEncoded("user=" + ABSENT))), contentStore);

            assertEquals(message(ABSENT, "text"), failure.getMessage());
            assertEquals(List.of(), RecordedSource.requests(RECORDING));
        }
    }

    @Test
    @Timeout(60)
    void thatANullInAContentKeyFailsBeforeAnythingIsPublished() throws Exception {
        try (ContentStore contentStore = store()) {
            EvaluationException failure = failure(items(addContent(POSITION, "key-" + ABSENT)), contentStore);

            assertEquals(message(ABSENT, "contentKey"), failure.getMessage());
            assertEquals(List.of("GET /items"), RecordedSource.requests(RECORDING));
            assertEquals(List.of(), positions(contentStore));
        }
    }

    @Test
    @Timeout(60)
    void thatANullInAStateValueFailsBeforeAnythingIsPublished() throws Exception {
        try (ContentStore contentStore = store()) {
            EvaluationException failure = failure(items(addContent(POSITION, "entry").storeState("note", ABSENT)),
                    contentStore);

            assertEquals(message(ABSENT, "state[note]"), failure.getMessage());
            assertEquals(List.of("GET /items"), RecordedSource.requests(RECORDING));
            assertEquals(List.of(), positions(contentStore));
        }
    }

    // a GET of /items that adds and publishes each item at its id
    static SpecificationBuilder items(AddContentBuilder addContent) {
        return Specification.start("NULLS", "a null in a template", "items")
                .configure(context().topic(TOPIC))
                .function(get("items")
                        .url(ORIGIN + "/items")
                        .pipe(sequence(jqpath(".items[]")).expected(jqpath(".id")))
                        .pipe(parallel(jqpath(".items[]"))
                                .variable("position", jqpath(".id"))
                                .pipe(addContent)
                                .pipe(publish(POSITION))));
    }

    static List<String> positions(ContentStore contentStore) throws InterruptedException {
        return StreamSnapshot.read(contentStore, TOPIC).lines().filter(line -> line.startsWith("position ")).toList();
    }
}
