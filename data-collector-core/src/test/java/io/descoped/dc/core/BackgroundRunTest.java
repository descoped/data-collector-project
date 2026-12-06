package io.descoped.dc.core;

import io.descoped.dc.core.executor.Worker;
import io.descoped.dc.core.executor.WorkerObserver;
import io.descoped.dc.test.server.TestServer;
import io.descoped.dc.test.server.TestServerExtension;
import io.descoped.dc.test.simulator.ScriptedSource;
import io.descoped.dc.test.simulator.ScriptedSource.Answer;
import io.descoped.dc.test.simulator.Simulator;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.extension.ExtendWith;

import javax.inject.Inject;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ForkJoinWorkerThread;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

/**
 * A run in the background, {@code Worker.runAsync()}, as the server starts every task.
 */
@ExtendWith(TestServerExtension.class)
class BackgroundRunTest {

    @Inject
    TestServer testServer;

    // On a machine with one or two processors the JVM's common pool has one thread. A run in the background once ran
    // in that pool: the first task of a server held its one thread for as long as it ran, and every integrity check
    // and recovery started after it waited. A run has a thread of its own. (The pool cannot be held by other work
    // here to show it: the JDK's HTTP client completes every answer of sendAsync through the common pool, for a
    // moment.)
    @Test
    @Timeout(60)
    void thatARunInTheBackgroundHasAThreadOfItsOwn() throws Exception {
        ScriptedSource source = Simulator.scripted();
        source.reset();
        source.script(request -> Answer.xml("<feed><entry><id>1</id></entry><entry><id>2</id></entry></feed>"));
        AtomicReference<Thread> ranOn = new AtomicReference<>();
        Worker worker = Worker.newBuilder()
                .specification(EngineCase.read("""
                        specification test "page" {
                          uses api 1, xpath 1
                          topic "topic"

                          get page "https://source.test/events" {
                            items xpath '/feed/entry' key xpath '/entry/id' {
                              store entry
                            }
                          }
                        }
                        """))
                .configuration(Map.of(
                        "content.stream.connector", "discarding",
                        "data.collector.http.hostMapping",
                        Simulator.hostMapping(testServer, EngineCase.ORIGIN, ScriptedSource.NAME)))
                .workerObserver(new WorkerObserver(observable -> ranOn.set(Thread.currentThread()), (observable, status) -> {
                }))
                .build();

        CompletableFuture<?> run = worker.runAsync();
        run.get(30, TimeUnit.SECONDS);

        assertEquals("dc-worker-" + worker.getWorkerId(), ranOn.get().getName());
        assertFalse(ranOn.get() instanceof ForkJoinWorkerThread, "not a thread of a fork-join pool");
        assertEquals(List.of("GET /events"), source.lines());
        source.reset();
    }
}
