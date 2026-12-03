package io.descoped.dc.core.executor;

import io.descoped.dc.api.Specification;
import io.descoped.dc.api.content.ContentStore;
import io.descoped.dc.api.content.ContentStoreInitializer;
import io.descoped.dc.api.content.ContentStream;
import io.descoped.dc.api.node.builder.NodeBuilder;
import io.descoped.dc.test.server.TestServer;
import io.descoped.dc.test.server.TestServerExtension;
import io.descoped.service.provider.api.ProviderConfigurator;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import javax.inject.Inject;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;

import static io.descoped.dc.api.Builders.context;
import static io.descoped.dc.api.Builders.execute;
import static io.descoped.dc.api.Builders.forEach;
import static io.descoped.dc.api.Builders.get;
import static io.descoped.dc.api.Builders.jqpath;
import static io.descoped.dc.api.Builders.paginate;
import static io.descoped.dc.api.Builders.status;
import static io.descoped.dc.api.Builders.whenVariableIsNull;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * The worker opens the producer of the page topic ({@code <topic>-pages}) before the run when a paginate the start
 * function reaches adds page content, and closes it when the run ends: also for a paginate behind an {@code Execute},
 * and for one reached through a {@code ForEach}, which the worker's traversal skipped before (A4).
 */
@ExtendWith(TestServerExtension.class)
class WorkerPageTopicTest {

    static final String TOPIC = "page-topic";
    static final String PRODUCER = "producer ";
    static final String CLOSE_TOPIC = "closeTopic ";

    @Inject
    TestServer testServer;

    // the start function is a GET whose response fails validation, so the run ends at its first request, after the
    // worker opened the producers; the paginate never runs
    Specification specification(NodeBuilder step) {
        return Specification.start("page-topic", "page topic", "start")
                .configure(context().topic(TOPIC))
                .function(get("start")
                        .url(testServer.testURL("/api/events?position=1&pageSize=1"))
                        .validate(status().success(201))
                        .pipe(step))
                .function(paginate("loop")
                        .variable("fromPosition", "1")
                        .addPageContent("fromPosition")
                        .iterate(execute("page"))
                        .until(whenVariableIsNull("nextPosition")))
                .function(get("page")
                        .url(testServer.testURL("/api/events?position=${fromPosition}&pageSize=1")))
                .end();
    }

    // the producers the worker opens and the topics it closes, in order
    List<String> topicsOpenedAndClosed(Specification specification) {
        List<String> calls = new CopyOnWriteArrayList<>();
        ContentStore contentStore = recording(ProviderConfigurator.configure(ContentStoreInitializer.class, "discarding", Map.of()), calls);
        try {
            Worker worker = Worker.newBuilder()
                    .specification(specification)
                    .contentStore(contentStore)
                    .build();
            assertThrows(RuntimeException.class, worker::run);
        } finally {
            contentStore.close();
        }
        return calls;
    }

    @Test
    void thatThePageTopicIsOpenedForAPaginateBehindAnExecute() {
        assertEquals(List.of(PRODUCER + TOPIC, PRODUCER + TOPIC + "-pages", CLOSE_TOPIC + TOPIC, CLOSE_TOPIC + TOPIC + "-pages"),
                topicsOpenedAndClosed(specification(execute("loop"))));
    }

    @Test
    void thatThePageTopicIsOpenedForAPaginateReachedThroughAForEach() {
        assertEquals(List.of(PRODUCER + TOPIC, PRODUCER + TOPIC + "-pages", CLOSE_TOPIC + TOPIC, CLOSE_TOPIC + TOPIC + "-pages"),
                topicsOpenedAndClosed(specification(forEach(jqpath(".[]")).pipe(execute("loop")))));
    }

    @Test
    void thatNoPageTopicIsOpenedWithoutAPaginateThatAddsPageContent() {
        assertEquals(List.of(PRODUCER + TOPIC, CLOSE_TOPIC + TOPIC),
                topicsOpenedAndClosed(specification(forEach(jqpath(".[]")).pipe(execute("page")))));
    }

    // the store, recording each producer opened through its stream and each topic closed
    static ContentStore recording(ContentStore store, List<String> calls) {
        ContentStream stream = store.contentStream();
        ContentStream recordingStream = proxy(ContentStream.class, (proxy, method, args) -> {
            if ("producer".equals(method.getName())) {
                calls.add(PRODUCER + args[0]);
            }
            return invoke(method, stream, args);
        });
        return proxy(ContentStore.class, (proxy, method, args) -> {
            if ("contentStream".equals(method.getName())) {
                return recordingStream;
            }
            if ("closeTopic".equals(method.getName())) {
                calls.add(CLOSE_TOPIC + args[0]);
            }
            return invoke(method, store, args);
        });
    }

    static <T> T proxy(Class<T> type, InvocationHandler handler) {
        return type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type}, handler));
    }

    static Object invoke(Method method, Object target, Object[] args) throws Throwable {
        try {
            return method.invoke(target, args);
        } catch (InvocationTargetException e) {
            throw e.getCause();
        }
    }
}
