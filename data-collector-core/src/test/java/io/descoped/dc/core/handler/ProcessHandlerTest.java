package io.descoped.dc.core.handler;

import io.descoped.dc.api.context.ExecutionContext;
import io.descoped.dc.api.http.BodyHandler;
import io.descoped.dc.api.http.Headers;
import io.descoped.dc.api.http.Response;
import io.descoped.dc.api.plan.PlanStep;
import io.descoped.dc.core.TestProcessors;
import io.descoped.dc.core.TestProcessors.ReturnNextPagePosition;
import io.descoped.dc.core.executor.Executor;
import io.descoped.dc.core.executor.ProcessorRegistry;
import io.descoped.dc.test.plan.PlanSteps;
import org.junit.jupiter.api.Test;

import java.util.Optional;
import java.util.Set;

import static io.descoped.dc.api.Builders.process;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

/*
 * The process handler of today's engine, run on a plan step outside a run (moved from GetTest). What a process step
 * does in a run is GetTest's and EngineNodeKindPinsTest's, written as text.
 */
class ProcessHandlerTest {

    static final String MISSING = "missing";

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

        ExecutionContext output = Executor.execute(PlanSteps.of(process(ReturnNextPagePosition.class)
                .output(TestProcessors.NEXT_POSITION).build()), input);
        assertNotNull(output);

        assertEquals(3L, output.variables().get(TestProcessors.NEXT_POSITION));
    }

    @Test
    void thatProcessorWithoutRequiredOutputFails() {
        ExecutionContext input = processInput("[{\"id\": \"1\"}]");
        PlanStep step = PlanSteps.of(process(ReturnNextPagePosition.class).output(MISSING).build());

        assertThrows(IllegalStateException.class, () -> Executor.execute(step, input));
    }

    // #57: every required output must be present, and a process without required outputs passes the check
    @Test
    void thatEveryRequiredOutputMustBePresent() {
        ExecutionContext input = processInput("[{\"id\": \"1\"}]");
        PlanStep oneOfTwo = PlanSteps.of(process(ReturnNextPagePosition.class)
                .output(TestProcessors.NEXT_POSITION).output(MISSING).build());
        PlanStep none = PlanSteps.of(process(ReturnNextPagePosition.class).build());

        assertThrows(IllegalStateException.class, () -> Executor.execute(oneOfTwo, input));
        assertNotNull(Executor.execute(none, input));
    }

    static class MockResponse implements Response {

        private final String url;
        private final Headers headers;
        private final int statusCode;
        private final byte[] payload;

        MockResponse(String url, Headers headers, int statusCode, byte[] payload) {
            this.url = url;
            this.headers = headers;
            this.statusCode = statusCode;
            this.payload = payload;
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
            return Optional.empty();
        }
    }
}
