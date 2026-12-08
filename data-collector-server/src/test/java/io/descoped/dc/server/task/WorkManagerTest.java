package io.descoped.dc.server.task;

import io.descoped.dc.core.executor.TerminationException;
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
    Worker worker(String specificationId, int stopAt) {
        String text = """
                specification %s "pages" {
                  uses api 1, jq 1, xpath 1, regex 1
                  topic "%s"
                  source "%s" {
                    header accept = "application/xml"
                  }

                  feed loop "/api/events?position=${fromPosition}&pageSize=10&stopAt=%d" {
                    start fromPosition = 1
                    items xpath '/feed/entry' key xpath '/entry/id' {
                      store entry
                    }
                    next fromPosition = xpath '/feed/link[@rel="next"]/@href' | regex '(?<=[?&]position=)[^&]*'
                  }
                }
                """.formatted(specificationId, specificationId, testServer.testURL(""), stopAt);
        return Worker.newBuilder()
                .specification(SpecificationTexts.read(text))
                .readAhead(5)
                .configuration(Map.of("content.stream.connector", "rawdata", "rawdata.client.provider", "memory"))
                .build();
    }

    // #45: the future of a worker that succeeds completes normally, not with a NullPointerException
    @Test
    void thatASuccessfulWorkersFutureCompletesNormally() throws Exception {
        WorkManager workManager = new WorkManager();
        WorkManager.JobId jobId = workManager.run(worker("work-manager-success", 20), null);

        CompletableFuture<?> future = workManager.future(jobId);
        future.get(30, TimeUnit.SECONDS);

        assertTrue(future.isDone() && !future.isCompletedExceptionally());
    }

    // #45: cancel stops the running workers and waits for them
    @Test
    void thatCancelStopsTheRunningWorkers() {
        WorkManager workManager = new WorkManager();
        WorkManager.JobId jobId = workManager.run(worker("work-manager-cancel", -1), null);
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
