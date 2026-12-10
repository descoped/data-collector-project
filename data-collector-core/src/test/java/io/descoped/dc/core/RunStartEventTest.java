package io.descoped.dc.core;

import io.descoped.dc.api.observer.EngineObserver;
import io.descoped.dc.api.observer.RunEvent;
import io.descoped.dc.core.executor.WorkerStatus;
import io.descoped.dc.core.security.Masking;
import io.descoped.dc.test.server.TestServer;
import io.descoped.dc.test.server.TestServerExtension;
import io.descoped.dc.testkit.simulator.ScriptedSource.Answer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.extension.ExtendWith;

import javax.inject.Inject;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * The event of a run's start that the engine observers hear, from text: the kind and id of the start function, the
 * topic, the timeouts, the request headers (the worker's when it was given some, else the specification's as written,
 * secret values masked), the certificate bundle and the number of items the run works on at once, told from the
 * model and plain values.
 */
@ExtendWith(TestServerExtension.class)
class RunStartEventTest {

    private static final String ACCEPT = "Accept";
    private static final String JSON = "application/json";
    private static final String TEXT = """
            specification start-event "the event of a run's start" {
              uses api 1, jq 1
              topic "start-topic"
              source "https://source.test" {
                header Authorization = "Bearer not-shown"
                header Accept = "application/json"
              }
              feed loop "https://source.test/events?from=${from}" {
                start from = 0
                items jq '.items[]' key jq '.id' {
                  store entry
                }
                next from = jq '.next'
              }
            }
            """;

    @Inject
    TestServer testServer;

    // the events of the runs of the specification, of this test's case only
    private static List<RunEvent> listen(EngineCase engineCase) {
        List<RunEvent> started = new CopyOnWriteArrayList<>();
        engineCase.listen(new EngineObserver() {
            @Override
            public void runStarted(RunEvent run) {
                if ("start-event".equals(run.worker().specificationId())) {
                    started.add(run);
                }
            }
        });
        return started;
    }

    @Test
    @Timeout(120)
    void theEventOfARunsStartTellsWhatTheRunIsSetUpWith() throws Exception {
        try (EngineCase engineCase = EngineCase.of(testServer)) {
            List<RunEvent> started = listen(engineCase);
            engineCase.source().script(_ -> Answer.json("{\"items\":[{\"id\":\"1\"}]}"));
            engineCase.configure("data.collector.worker.threads", "3")
                    .configure("data.collector.http.client.timeout.seconds", "7");

            assertEquals(WorkerStatus.COMPLETED, engineCase.run(TEXT).status());

            assertEquals(1, started.size());
            RunEvent event = started.getFirst();
            assertEquals("Feed", event.start().type());
            assertEquals("loop", event.start().id());
            assertEquals(event.worker().workerId(), event.start().workerId());
            assertEquals("start-topic", event.topic());
            assertEquals(new RunEvent.Settings(7, 15,
                    Map.of("Authorization", List.of(Masking.MASK), ACCEPT, List.of(JSON)), null, 3, 3),
                    event.settings());
        }
    }

    @Test
    @Timeout(120)
    void theHeadersGivenToTheWorkerAreTheHeadersOfTheEvent() throws Exception {
        try (EngineCase engineCase = EngineCase.of(testServer)) {
            List<RunEvent> started = listen(engineCase);
            engineCase.source().script(_ -> Answer.json("{\"items\":[]}"));
            engineCase.settings().header(ACCEPT, "application/xml");

            assertEquals(WorkerStatus.COMPLETED, engineCase.run("""
                    specification start-event "a run without a feed" {
                      uses api 1, jq 1
                      topic "start-topic"
                      source "https://source.test" {
                        header Accept = "application/json"
                      }

                      get page "https://source.test/events" {
                        items jq '.items[]' key jq '.id' {
                          store entry
                        }
                      }
                    }
                    """).status());

            RunEvent event = started.getFirst();
            assertEquals("Get", event.start().type());
            assertEquals("page", event.start().id());
            assertEquals(Map.of(ACCEPT, List.of("application/xml")), event.settings().headers());
            assertNull(event.settings().sslBundleName());
            assertEquals(Runtime.getRuntime().availableProcessors() + 2, event.settings().corePoolSize());
        }
    }
}
