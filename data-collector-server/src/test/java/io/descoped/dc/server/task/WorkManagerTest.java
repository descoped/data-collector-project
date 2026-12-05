package io.descoped.dc.server.task;

import io.descoped.dc.api.TerminationException;
import io.descoped.dc.core.executor.Worker;
import io.descoped.dc.server.SpecificationTexts;
import io.descoped.dc.test.server.TestServer;
import io.descoped.dc.test.server.TestServerExtension;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import javax.inject.Inject;
import java.time.Duration;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/*
 * The work manager runs workers built from the text of a specification, read into its model as the server reads the
 * body of PUT /tasks, against the test server's feed.
 */
@ExtendWith(TestServerExtension.class)
class WorkManagerTest {

    @Inject
    TestServer testServer;

    // pages through the mock feed to stopAt; -1 never stops
    Worker.WorkerBuilder worker(String specificationId, int stopAt) {
        String text = """
                specification %s "pages" {
                  topic "%s"
                  header accept = "application/xml"

                  var nextPosition = "1"

                  paginate loop {
                    cursor fromPosition = nextPosition
                    until nextPosition is null
                    read-ahead 5
                    call page()
                  }

                  get page "%s?position=${fromPosition}&pageSize=10&stopAt=%d" {
                    items xpath '/feed/entry' key xpath '/entry/id' {
                      store entry
                    }
                    next nextPosition = xpath '/feed/link[@rel="next"]/@href' | regex '(?<=[?&]position=)[^&]*'
                  }
                }
                """.formatted(specificationId, specificationId, testServer.testURL("/api/events"), stopAt);
        return Worker.newBuilder()
                .specification(SpecificationTexts.read(text))
                .configuration(Map.of("content.stream.connector", "rawdata", "rawdata.client.provider", "memory"));
    }

    // #45: the future of a worker that succeeds completes normally, not with a NullPointerException
    @Test
    void thatASuccessfulWorkersFutureCompletesNormally() throws Exception {
        WorkManager workManager = new WorkManager();
        WorkManager.JobId jobId = workManager.run(worker("work-manager-success", 20));

        CompletableFuture<?> future = workManager.future(jobId);
        future.get(30, TimeUnit.SECONDS);

        assertTrue(future.isDone() && !future.isCompletedExceptionally());
    }

    // #45: cancel stops the running workers and waits for them
    @Test
    void thatCancelStopsTheRunningWorkers() {
        WorkManager workManager = new WorkManager();
        WorkManager.JobId jobId = workManager.run(worker("work-manager-cancel", -1));
        CompletableFuture<?> future = workManager.future(jobId);
        assertThrows(TimeoutException.class, () -> future.get(1, TimeUnit.SECONDS), "the worker pages without end");

        workManager.cancel(Duration.ofSeconds(30));

        assertTrue(future.isDone(), "the worker stopped within the timeout");
        ExecutionException stopped = assertThrows(ExecutionException.class, future::get);
        assertTrue(causes(stopped).anyMatch(TerminationException.class::isInstance), "it ended with its termination: " + stopped);
    }

    static Stream<Throwable> causes(Throwable throwable) {
        return Stream.iterate(throwable, Objects::nonNull, Throwable::getCause);
    }
}
