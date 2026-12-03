package io.descoped.dc.server;

import io.descoped.dc.api.Specification;
import io.descoped.dc.test.client.TestClient;
import io.descoped.dc.test.server.TestServer;
import io.descoped.dc.test.server.TestServerExtension;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.extension.ExtendWith;

import javax.inject.Inject;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.LockSupport;

import static io.descoped.dc.api.Builders.context;
import static io.descoped.dc.api.Builders.get;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

@ExtendWith(TestServerExtension.class)
class RoutingTest {

    @Inject
    TestServer server;

    @Inject
    TestClient client;

    // S3: the first path segment names the controller, exactly. Before, a segment no controller has went to the
    // controller that sorted before it, so /zzz reached the tasks
    @Test
    void thatAPathNoControllerHasIsNotFound() {
        assertEquals(404, client.get("/zzz").response().statusCode());
        assertEquals(404, client.get("/tasksx").response().statusCode());
        assertEquals(404, client.get("/pingx").response().statusCode());
        assertEquals(404, client.get("/").response().statusCode());

        assertEquals(200, client.get("/ping").response().statusCode());
        assertEquals(200, client.get("/ping/any").response().statusCode());
        assertEquals(200, client.get("/tasks").response().statusCode());
    }

    // S1: the body of PUT /tasks is UTF-8. Before, it was read as ISO-8859-1, and the id below came out damaged
    @Test
    @Timeout(60)
    void thatASpecificationIsReadAsUtf8() {
        String id = "s1-bl\u00e5b\u00e6r-\u65e5\u672c";
        String specification = Specification.start(id, "a name outside ASCII", "list")
                .configure(context().topic("s1-utf8"))
                .function(get("list").url(server.testURL("/api/events?position=1&pageSize=1")))
                .serialize();

        client.put("/tasks", specification).expect201Created();

        // the task is listed while it runs, and in the worker history when it has ended
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(30);
        boolean found = false;
        while (!found && System.nanoTime() < deadline) {
            found = client.get("/health").expect200Ok().body().contains(id);
            if (!found) {
                LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(100));
            }
        }
        assertTrue(found, "the health report names the specification by its id");
    }
}
