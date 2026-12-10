package io.descoped.dc.core;

import io.descoped.dc.api.content.ContentStore;
import io.descoped.dc.api.content.ContentStream;
import io.descoped.dc.core.executor.WorkerStatus;
import io.descoped.dc.test.server.TestServer;
import io.descoped.dc.test.server.TestServerExtension;
import io.descoped.dc.testkit.simulator.ScriptedSource.Answer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.extension.ExtendWith;

import javax.inject.Inject;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * The worker opens the producer of the page topic ({@code <topic>-pages}) before the run when the start function
 * reaches a feed, which keeps its pages, and closes it when the run ends: also for a feed behind a call, and for one
 * reached through an {@code each}, which the worker's traversal skipped before (A4). Each test is the text of a
 * specification (EngineCase) on the case's store, wrapped to record the producers opened and the topics closed.
 */
@ExtendWith(TestServerExtension.class)
class WorkerPageTopicTest {

    static final String TOPIC = "page-topic";
    static final String PRODUCER = "producer ";
    static final String CLOSE_TOPIC = "closeTopic ";

    // the start function is a GET whose response is not accepted, so the run ends at its first request, tried three
    // times, after the worker opened the producers; the feed never runs. The blank: the start function's step
    static final String SPECIFICATION = """
            specification page-topic "page topic" {
              uses api 1, jq 1, xpath 1, regex 1
              topic "page-topic"
              parameter first = "1"

              get start "https://source.test/events?position=1&pageSize=1" {
                accept 201
                %s
              }

              feed loop "https://source.test/events?position=${fromPosition}&pageSize=1" {
                start fromPosition = "${first}"
                next fromPosition = jq '.next'
              }

              get page(fromPosition) "https://source.test/events?position=${fromPosition}&pageSize=1" {
              }
            }
            """;

    @Inject
    TestServer testServer;

    // the producers the worker opens and the topics it closes, in order
    List<String> topicsOpenedAndClosed(String step) throws InterruptedException {
        try (EngineCase engineCase = EngineCase.of(testServer)) {
            engineCase.source().script(request -> Answer.json("[]"));
            engineCase.settings().closeTopicsAtEnd();
            List<String> calls = new CopyOnWriteArrayList<>();
            assertEquals(WorkerStatus.FAILED,
                    engineCase.run(SPECIFICATION.formatted(step), recording(engineCase.store(), calls)).status());
            String start = "GET /events?position=1&pageSize=1";
            assertEquals(List.of(start, start, start), engineCase.source().lines(), "a status not accepted is tried three times");
            return calls;
        }
    }

    @Test
    @Timeout(120)
    void thatThePageTopicIsOpenedForAFeedBehindACall() throws Exception {
        assertEquals(List.of(PRODUCER + TOPIC, PRODUCER + TOPIC + "-pages", CLOSE_TOPIC + TOPIC, CLOSE_TOPIC + TOPIC + "-pages"),
                topicsOpenedAndClosed("call loop()"));
    }

    @Test
    @Timeout(120)
    void thatThePageTopicIsOpenedForAFeedReachedThroughAnEach() throws Exception {
        assertEquals(List.of(PRODUCER + TOPIC, PRODUCER + TOPIC + "-pages", CLOSE_TOPIC + TOPIC, CLOSE_TOPIC + TOPIC + "-pages"),
                topicsOpenedAndClosed("""
                        each jq '.[]' {
                            call loop()
                          }"""));
    }

    @Test
    @Timeout(120)
    void thatNoPageTopicIsOpenedWithoutAFeed() throws Exception {
        assertEquals(List.of(PRODUCER + TOPIC, CLOSE_TOPIC + TOPIC),
                topicsOpenedAndClosed("""
                        each jq '.[]' {
                            call page(fromPosition = jq '.id')
                          }"""));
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
