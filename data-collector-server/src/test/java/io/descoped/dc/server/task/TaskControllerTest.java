package io.descoped.dc.server.task;

import io.descoped.config.DynamicConfiguration;
import io.descoped.dc.api.Specification;
import io.descoped.dc.api.node.builder.SpecificationBuilder;
import io.descoped.dc.application.health.HealthResourceFactory;
import io.descoped.dc.application.security.AuthenticationHandler;
import io.descoped.dc.application.spi.Authenticator;
import io.descoped.dc.server.content.ContentStoreComponent;
import io.descoped.dc.test.server.TestServer;
import io.descoped.dc.test.server.TestServerExtension;
import io.undertow.Undertow;
import io.undertow.server.HttpServerExchange;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.extension.ExtendWith;

import javax.inject.Inject;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static io.descoped.dc.api.Builders.context;
import static io.descoped.dc.api.Builders.get;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

@ExtendWith(TestServerExtension.class)
class TaskControllerTest {

    @Inject
    TestServer testServer;

    // S2: PUT /tasks parses the specification and builds (and so compiles) the worker in the callback that gets the
    // body. Undertow calls it on the connection's I/O thread when the body was not all there at the first read, as with
    // a body that comes after the request's head. The task is created on a worker thread all the same
    @Test
    @Timeout(60)
    void thatATaskWhoseBodyComesLateIsCreatedOffTheIoThread() throws Exception {
        AtomicReference<Thread> creatingThread = new AtomicReference<>();
        CountDownLatch created = new CountDownLatch(1);
        WorkerService workerService = recordingWorkerService(testServer.getConfiguration(), creatingThread, created);
        CountDownLatch authenticated = new CountDownLatch(1);
        Set<Thread> ioThreads = ConcurrentHashMap.newKeySet();
        AuthenticationHandler authentication = new AuthenticationHandler(passing(authenticated), new TaskController(workerService));
        Undertow server = Undertow.builder()
                .addHttpListener(0, "localhost")
                .setHandler(exchange -> {
                    // the root handler runs on the connection's I/O thread, the thread that reads the body
                    if (exchange.isInIoThread()) {
                        ioThreads.add(Thread.currentThread());
                    }
                    authentication.handleRequest(exchange);
                })
                .build();
        server.start();
        try {
            int port = ((InetSocketAddress) server.getListenerInfo().getFirst().getAddress()).getPort();
            byte[] body = Specification.start("s2", "a body that comes late", "list")
                    .configure(context().topic("s2"))
                    .function(get("list").url("http://localhost/list"))
                    .serialize().getBytes(StandardCharsets.UTF_8);
            try (Socket socket = new Socket("localhost", port)) {
                OutputStream out = socket.getOutputStream();
                out.write(("PUT /tasks HTTP/1.1\r\nHost: localhost\r\nContent-Type: application/json\r\nContent-Length: "
                        + body.length + "\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
                out.flush();
                // the controller reads the body once the request is authenticated, and finds none yet
                assertTrue(authenticated.await(20, TimeUnit.SECONDS), "the request is authenticated");
                assertFalse(created.await(200, TimeUnit.MILLISECONDS), "no task is created before its body has come");
                out.write(body);
                out.flush();

                String statusLine = new BufferedReader(new InputStreamReader(socket.getInputStream(), StandardCharsets.US_ASCII)).readLine();
                assertEquals("HTTP/1.1 409 Conflict", statusLine, "the recording service refuses every task");
            }
        } finally {
            server.stop();
        }

        assertFalse(ioThreads.isEmpty(), "the request came in on an I/O thread");
        assertNotNull(creatingThread.get());
        assertFalse(ioThreads.contains(creatingThread.get()), "the task is created on " + creatingThread.get().getName());
    }

    // a service that records the thread a task is created on, and refuses the task
    private static WorkerService recordingWorkerService(DynamicConfiguration configuration, AtomicReference<Thread> creatingThread,
                                                        CountDownLatch created) {
        return new WorkerService(configuration, HealthResourceFactory.create(), null, ContentStoreComponent.create(configuration)) {
            @Override
            public String createOrRejectTask(SpecificationBuilder specificationBuilder) {
                creatingThread.set(Thread.currentThread());
                created.countDown();
                return null;
            }
        };
    }

    // an authenticator that lets every request through, and counts them down
    private static Authenticator passing(CountDownLatch authenticated) {
        return new Authenticator() {
            @Override
            public String name() {
                return "passing";
            }

            @Override
            public void initialize(DynamicConfiguration configuration) {
                // nothing to read
            }

            @Override
            public boolean authenticate(HttpServerExchange exchange) {
                authenticated.countDown();
                return true;
            }

            @Override
            public String challenge() {
                return "Bearer";
            }
        };
    }
}
