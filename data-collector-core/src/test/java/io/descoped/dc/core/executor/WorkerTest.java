package io.descoped.dc.core.executor;

import io.descoped.dc.api.Specification;
import io.descoped.dc.api.context.ExecutionContext;
import io.descoped.dc.api.http.Client;
import io.descoped.dc.api.node.Execute;
import io.descoped.dc.api.node.Node;
import io.descoped.dc.api.node.Paginate;
import io.descoped.dc.api.node.WhenVariableIsNull;
import io.descoped.dc.api.node.builder.SpecificationBuilder;
import io.descoped.dc.api.plan.Diagnostic;
import io.descoped.dc.api.plan.PlanException;
import io.descoped.dc.core.health.HealthWorkerMonitor;
import io.descoped.dc.core.health.HealthWorkerResource;
import io.descoped.dc.core.observer.EngineObservers;
import io.descoped.dc.test.server.TestServer;
import io.descoped.dc.test.server.TestServerExtension;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import javax.inject.Inject;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static io.descoped.dc.api.Builders.context;
import static io.descoped.dc.api.Builders.execute;
import static io.descoped.dc.api.Builders.get;
import static io.descoped.dc.api.Builders.paginate;
import static io.descoped.dc.api.Builders.status;
import static io.descoped.dc.api.Builders.whenVariableIsNull;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

@ExtendWith(TestServerExtension.class)
class WorkerTest {

    @Inject
    TestServer testServer;

    SpecificationBuilder specification(String path) {
        return Specification.start("test", "page", "page")
                .configure(context().topic("topic"))
                .function(get("page")
                        .url(testServer.testURL(path))
                        .validate(status().successRange(200, 299)));
    }

    @Test
    void thatBuilderAppliesHttpAndThreadConfiguration() {
        Worker worker = Worker.newBuilder()
                .specification(specification("/api/events?position=1&pageSize=1"))
                .configuration(Map.of(
                        "data.collector.http.version", "http_1_1",
                        "data.collector.http.followRedirects", "normal",
                        "data.collector.worker.threads", "2"))
                .printConfiguration()
                .build();

        Client client = worker.context().services().get(Client.class);
        assertEquals(Client.Version.HTTP_1_1, client.version());
        assertEquals("test", worker.getSpecificationId());
    }

    // the client is the worker's own, so the run closes it: its threads and connections do not outlive the worker
    @Test
    void thatTheRunClosesTheWorkersClient() throws InterruptedException {
        Worker worker = Worker.newBuilder()
                .specification(specification("/api/events?position=1&pageSize=1"))
                .build();
        java.net.http.HttpClient httpClient = (java.net.http.HttpClient) worker.context().services().get(Client.class).getDelegate();
        assertFalse(httpClient.isTerminated());

        worker.run();

        assertTrue(httpClient.awaitTermination(java.time.Duration.ofSeconds(20)), "the client is closed when the run ends");
    }

    @Test
    void thatBuilderTakesABuiltSpecification() {
        Specification specification = specification("/api/events?position=1&pageSize=1").end();
        Worker.WorkerBuilder builder = Worker.newBuilder()
                .specification(specification)
                .printConfiguration();
        Worker worker = builder.build();

        assertEquals(specification, builder.getSpecification());
        assertEquals("test", worker.getSpecificationId());
        assertEquals("page", worker.getSpecificationName());
        assertEquals("topic", worker.topic());
    }

    @Test
    void thatBuilderNeedsASpecification() {
        Worker.WorkerBuilder builder = Worker.newBuilder();
        assertThrows(IllegalStateException.class, builder::build);
    }

    // the builder compiles the specification: one that does not compile is refused with the compile's diagnostics.
    @Test
    void thatBuilderRefusesASpecificationThatDoesNotCompile() {
        Specification built = specification("/api/events?position=1&pageSize=1").end();
        Paginate loop = new Paginate("loop", Map.of(), List.of(new Execute("missing", List.of(), Map.of())), 0,
                new WhenVariableIsNull("next"), false, null);
        Map<String, Node> functions = new LinkedHashMap<>(built.functions());
        functions.put("loop", loop);
        Specification specification = new Specification(built.id(), built.name(), built.flowContext(), built.security(),
                "loop", functions);
        Worker.WorkerBuilder builder = Worker.newBuilder().specification(specification);

        PlanException refused = assertThrows(PlanException.class, builder::build);

        assertEquals(1, refused.diagnostics().size(), refused.getMessage());
        Diagnostic diagnostic = refused.diagnostics().getFirst();
        assertEquals("execute.unknown-function", diagnostic.code());
        assertEquals("loop#0", diagnostic.address().toString());
        assertTrue(refused.getMessage().contains("execute.unknown-function loop#0 (executeId): "), refused.getMessage());
    }

    @Test
    void thatRunUpdatesTheHealthMonitor() {
        Worker worker = Worker.newBuilder()
                .specification(specification("/api/events?position=1&pageSize=1"))
                .build();
        HealthWorkerMonitor monitor = new HealthWorkerResource(worker.getWorkerId(), null).getMonitor();
        EngineObservers.instance().add(monitor);

        ExecutionContext output;
        try {
            output = worker.run();
        } finally {
            EngineObservers.instance().remove(monitor);
        }

        assertNotNull(output);
        assertEquals(WorkerStatus.COMPLETED, monitor.status());
    }

    @Test
    void thatPaginationUpdatesTheHealthMonitor() {
        Worker worker = Worker.newBuilder()
                .specification(Specification.start("test", "loop", "loop")
                        .configure(context().topic("topic"))
                        .function(paginate("loop")
                                .iterate(execute("page"))
                                .until(whenVariableIsNull("nextPosition")))
                        .function(get("page")
                                .url(testServer.testURL("/api/events?position=1&pageSize=1"))
                                .validate(status().successRange(200, 299))))
                .build();
        HealthWorkerMonitor monitor = new HealthWorkerResource(worker.getWorkerId(), null).getMonitor();
        EngineObservers.instance().add(monitor);

        try {
            worker.run();
        } finally {
            EngineObservers.instance().remove(monitor);
        }

        assertEquals(WorkerStatus.COMPLETED, monitor.status());
    }

    @Test
    void thatRunAsyncPassesTheFailureOn() {
        Worker worker = Worker.newBuilder()
                .specification(specification("/api/does-not-exist"))
                .build();
        HealthWorkerMonitor monitor = new HealthWorkerResource(worker.getWorkerId(), null).getMonitor();
        EngineObservers.instance().add(monitor);

        CompletableFuture<ExecutionContext> future = worker.runAsync();

        try {
            assertThrows(CompletionException.class, future::join);
        } finally {
            EngineObservers.instance().remove(monitor);
        }
        assertEquals(WorkerStatus.FAILED, monitor.status());
    }

    // #46: the contexts of a worker share its global state on every thread of its pool
    @Test
    void thatTheGlobalStateIsSharedSafely() throws Exception {
        Worker worker = Worker.newBuilder()
                .specification(specification("/api/events"))
                .build();
        ExecutionContext context = worker.context();
        int threads = 8;
        int keys = 500;

        List<CompletableFuture<Void>> writers = new ArrayList<>();
        try (ExecutorService executor = Executors.newFixedThreadPool(threads)) {
            for (int thread = 0; thread < threads; thread++) {
                int t = thread;
                writers.add(CompletableFuture.runAsync(() -> {
                    for (int key = 0; key < keys; key++) {
                        ExecutionContext.of(context).globalState("key-" + t + "-" + key, key);
                        ExecutionContext.of(context).join(ExecutionContext.of(context));
                        // a context of its own global state, as a handler joins the specification's global context
                        ExecutionContext.of(context).join(ExecutionContext.empty());
                    }
                }, executor));
            }
            CompletableFuture.allOf(writers.toArray(new CompletableFuture<?>[0])).get(60, TimeUnit.SECONDS);
        }

        for (int thread = 0; thread < threads; thread++) {
            for (int key = 0; key < keys; key += 50) {
                assertEquals(key, (Integer) context.state("key-" + thread + "-" + key), "key-" + thread + "-" + key);
            }
        }
    }
}
