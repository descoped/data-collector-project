package io.descoped.dc.core;

import io.descoped.dc.api.observer.ContentEvent;
import io.descoped.dc.api.observer.EngineObserver;
import io.descoped.dc.api.observer.HostEvent;
import io.descoped.dc.api.observer.LimitWindow;
import io.descoped.dc.api.observer.NodeEvent;
import io.descoped.dc.api.observer.Observation;
import io.descoped.dc.api.observer.PositionEvent;
import io.descoped.dc.api.observer.RequestEvent;
import io.descoped.dc.api.observer.RequestObservation;
import io.descoped.dc.api.observer.RunEvent;
import io.descoped.dc.api.observer.WorkerEvent;
import io.descoped.dc.core.EngineCase.Ending;
import io.descoped.dc.core.EngineCase.Message;
import io.descoped.dc.core.EngineCase.Status;
import io.descoped.dc.test.server.TestServer;
import io.descoped.dc.test.server.TestServerExtension;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.extension.ExtendWith;

import javax.inject.Inject;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/*
 * The engine's side of the contract of an engine observer (EngineObserverContract, data-collector-testutils): an
 * observer that throws on every event, and whose observations throw, never stops a run nor changes what it does. The
 * run collects the same stream, the same pages and sends the same requests as a run without it.
 */
@ExtendWith(TestServerExtension.class)
class ThrowingObserverTest {

    static final String TOPIC = "throwing-observer";

    // three pages of ten entries, read ahead
    static final String SPECIFICATION = """
            specification throwing-observer "throwing observer" {
              uses api 1, jq 1
              topic "throwing-observer"
              parameter nextPosition = "1"

              feed page-loop "https://source.test/observer/events?position=${fromPosition}&pageSize=10&stopAt=30" {
                start fromPosition = "${nextPosition}"
                items jq '.items[]' key jq '.id' {
                  store entry
                }
                next fromPosition = jq '.next'
              }
            }
            """;

    @Inject
    TestServer testServer;

    // what a caller sees of a run: how it ended, its stream and its pages, and the requests the source got, sorted
    record Seen(Status status, List<String> positions, List<String> entries, List<String> pages,
                List<String> requests) {
    }

    private Seen run(EngineObserver observer) throws Exception {
        try (EngineCase engineCase = EngineCase.of(testServer)) {
            engineCase.source().script(WorkerHealthEventsTest::events);
            if (observer != null) {
                engineCase.listen(observer);
            }
            Ending ending = engineCase.run(SPECIFICATION);
            List<Message> messages = engineCase.messages(TOPIC);
            return new Seen(ending.status(), engineCase.positions(TOPIC),
                    messages.stream().map(message -> message.text("entry")).toList(), engineCase.pages(TOPIC),
                    engineCase.source().lines().stream().sorted().toList());
        }
    }

    @Test
    @Timeout(120)
    void thatAnObserverThatThrowsChangesNothingOfTheRun() throws Exception {
        Seen without = run(null);
        Throwing throwing = new Throwing();
        Seen with = run(throwing);

        assertEquals(Status.COMPLETED, without.status());
        assertEquals(30, without.positions().size());
        assertEquals(without, with);
        assertTrue(throwing.calls.get() > 0, "the observer was told the run's events");
    }

    // an observer that throws on every event, and whose observations throw
    static final class Throwing implements EngineObserver {

        final AtomicInteger calls = new AtomicInteger();

        private RuntimeException fail() {
            calls.incrementAndGet();
            return new IllegalStateException("the observer fails");
        }

        @Override
        public void workerStarted(WorkerEvent worker) {
            throw fail();
        }

        @Override
        public void workerFinished(WorkerEvent worker, String status) {
            throw fail();
        }

        @Override
        public void runStarted(RunEvent run) {
            throw fail();
        }

        @Override
        public void runEnded(WorkerEvent worker, String status, Instant ended, Throwable failure) {
            throw fail();
        }

        @Override
        public RequestObservation requestStarted(RequestEvent request) {
            calls.incrementAndGet();
            return new RequestObservation() {
                @Override
                public void responded(int statusCode, boolean emptyResponse) {
                    throw fail();
                }

                @Override
                public void failed(Throwable failure) {
                    throw fail();
                }

                @Override
                public void close() {
                    throw fail();
                }
            };
        }

        @Override
        public void requestRetried(RequestEvent request, int attempt) {
            throw fail();
        }

        @Override
        public void attemptFailed(NodeEvent operation, int attempt) {
            throw fail();
        }

        @Override
        public void requestCompleted(NodeEvent operation, Duration duration) {
            throw fail();
        }

        @Override
        public void operationFailed(RequestEvent request, Throwable failure) {
            throw fail();
        }

        @Override
        public void pageCompleted(NodeEvent feed) {
            throw fail();
        }

        @Override
        public void feedStarted(NodeEvent feed, int readAhead) {
            throw fail();
        }

        @Override
        public void pageStarted(NodeEvent feed) {
            throw fail();
        }

        @Override
        public void pageEntriesCompleted(NodeEvent feed) {
            throw fail();
        }

        @Override
        public void positionsExpected(NodeEvent feed, int count) {
            throw fail();
        }

        @Override
        public void positionsCompleted(NodeEvent feed, int count) {
            throw fail();
        }

        @Override
        public void entryFannedOut(NodeEvent parallel) {
            throw fail();
        }

        @Override
        public Observation addingPage(ContentEvent content) {
            throw fail();
        }

        @Override
        public void entryBuffered(ContentEvent content) {
            throw fail();
        }

        @Override
        public void documentBuffered(ContentEvent content) {
            throw fail();
        }

        @Override
        public Observation publishing(ContentEvent content, int positions) {
            calls.incrementAndGet();
            return new Observation() {
                @Override
                public void failed(Throwable failure) {
                    throw fail();
                }

                @Override
                public void close() {
                    throw fail();
                }
            };
        }

        @Override
        public void positionsReleased(PositionEvent first, PositionEvent last) {
            throw fail();
        }

        @Override
        public void limitChanged(HostEvent host, int from, int to, String why) {
            throw fail();
        }

        @Override
        public void limitWindowEnded(HostEvent host, LimitWindow window) {
            throw fail();
        }

        @Override
        public void hostPaused(HostEvent host, Instant until, String why) {
            throw fail();
        }

        @Override
        public void hostBlocked(HostEvent host, String why, boolean last) {
            throw fail();
        }

        @Override
        public void retryRefused(HostEvent host) {
            throw fail();
        }
    }
}
