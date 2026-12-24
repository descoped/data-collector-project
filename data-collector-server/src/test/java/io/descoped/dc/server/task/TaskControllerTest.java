package io.descoped.dc.server.task;

import io.descoped.config.DynamicConfiguration;
import io.descoped.dc.api.content.ContentStore;
import io.descoped.dc.api.model.Specification;
import io.descoped.dc.server.base.controller.DispatchController;
import io.descoped.dc.server.base.health.HealthResourceFactory;
import io.descoped.dc.server.base.security.AuthenticationHandler;
import io.descoped.dc.server.base.spi.Authenticator;
import io.descoped.dc.server.base.spi.Controller;
import io.descoped.dc.server.content.ContentStoreComponent;
import io.descoped.dc.server.specification.SpecificationController;
import io.descoped.dc.test.server.TestServer;
import io.descoped.dc.test.server.TestServerExtension;
import io.undertow.Undertow;
import io.undertow.server.HttpServerExchange;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.extension.ExtendWith;

import javax.inject.Inject;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.lang.reflect.Proxy;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.NavigableMap;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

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
        AuthenticationHandler authentication = new AuthenticationHandler(passing(authenticated),
                new TaskController(testServer.getConfiguration(), workerService));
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
            byte[] body = """
                    specification s2 "a body that comes late" {
                      uses api 1
                      topic "s2"

                      get list "http://localhost/list" {
                      }
                    }
                    """.getBytes(StandardCharsets.UTF_8);
            try (Socket socket = new Socket("localhost", port)) {
                OutputStream out = socket.getOutputStream();
                out.write(("PUT /tasks HTTP/1.1\r\nHost: localhost\r\nContent-Type: text/plain; charset=utf-8\r\nContent-Length: "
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

    // a specification that is refused, for a wrong call or because it cannot be read, and one that is only
    // validated, create no task and do not touch the content store: no topic is opened
    @Test
    @Timeout(60)
    void thatARefusedOrValidatedSpecificationStartsNothing() throws Exception {
        List<String> storeCalls = new CopyOnWriteArrayList<>();
        WorkerService workerService = new WorkerService(testServer.getConfiguration(), HealthResourceFactory.create(), null,
                recordingContentStore(testServer.getConfiguration(), storeCalls));
        NavigableMap<String, Controller> controllers = new TreeMap<>(Map.of(
                "/tasks", new TaskController(testServer.getConfiguration(), workerService),
                "/specifications", new SpecificationController(testServer.getConfiguration(), workerService)));
        Undertow server = Undertow.builder()
                .addHttpListener(0, "localhost")
                .setHandler(new AuthenticationHandler(passing(new CountDownLatch(1)), new DispatchController(controllers)))
                .build();
        server.start();
        try (HttpClient client = HttpClient.newHttpClient()) {
            String base = "http://localhost:" + ((InetSocketAddress) server.getListenerInfo().getFirst().getAddress()).getPort();
            String wrongCall = """
                    specification refused "a wrong call" {
                      uses api 1, sign 1
                      topic "refused"

                      get list "http://localhost/list?from=${sign.hmac()}" {
                      }
                    }
                    """;

            assertEquals(400, send(client, "PUT", base + "/tasks", wrongCall).statusCode());
            assertEquals(400, send(client, "PUT", base + "/tasks", "specification { not a specification").statusCode());
            assertEquals(200, send(client, "POST", base + "/specifications/validate", wrongCall).statusCode());

            assertTrue(workerService.list().isEmpty(), "no task is created");
            assertEquals(List.of(), storeCalls, "the content store is not touched, so no topic is opened");
        } finally {
            server.stop();
        }
    }

    private static HttpResponse<String> send(HttpClient client, String method, String uri, String body)
            throws IOException, InterruptedException {
        return client.send(HttpRequest.newBuilder(URI.create(uri)).method(method, HttpRequest.BodyPublishers.ofString(body)).build(),
                HttpResponse.BodyHandlers.ofString());
    }

    // a content store component whose store records every call made to it, and does nothing
    @SuppressWarnings("try") // Component.close() is declared to throw Exception
    private static ContentStoreComponent recordingContentStore(DynamicConfiguration configuration, List<String> calls) {
        ContentStore recording = (ContentStore) Proxy.newProxyInstance(ContentStore.class.getClassLoader(),
                new Class<?>[]{ContentStore.class}, (proxy, method, args) -> {
                    calls.add(method.getName());
                    return null;
                });
        return new ContentStoreComponent(configuration) {
            @Override
            @SuppressWarnings("unchecked") // the caller names the delegate's type
            public <R> R getDelegate() {
                return (R) recording;
            }
        };
    }

    // a service that records the thread a task is created on, and refuses the task
    private static WorkerService recordingWorkerService(DynamicConfiguration configuration, AtomicReference<Thread> creatingThread,
                                                        CountDownLatch created) {
        return new WorkerService(configuration, HealthResourceFactory.create(), null, ContentStoreComponent.create(configuration)) {
            @Override
            public String createOrRejectTask(Specification specification, TaskSettings settings) {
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
