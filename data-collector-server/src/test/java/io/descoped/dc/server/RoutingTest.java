package io.descoped.dc.server;

import io.descoped.dc.test.client.TestClient;
import io.descoped.dc.test.server.TestServerExtension;
import io.descoped.dc.test.source.EventFeed;
import io.descoped.dc.testkit.simulator.SourceHost;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.extension.ExtendWith;

import javax.inject.Inject;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.LockSupport;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

@ExtendWith(TestServerExtension.class)
class RoutingTest {

    final SourceHost feed = EventFeed.serve();

    @AfterEach
    void stopTheFeed() {
        feed.close();
    }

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

    // S1: the body of PUT /tasks is UTF-8. Before, it was read as ISO-8859-1, and the name below came out damaged
    @Test
    @Timeout(60)
    void thatASpecificationIsReadAsUtf8() {
        String name = "s1-bl\u00e5b\u00e6r-\u65e5\u672c";
        String specification = """
                specification s1-utf8 "%s" {
                  uses api 1, jq 1, xpath 1, regex 1
                  topic "s1-utf8"

                  get list "%s" {
                  }
                }
                """.formatted(name, EventFeed.url(feed, "/api/events?position=1&pageSize=1"));

        String location = client.put("/tasks", specification).expect201Created().response().headers()
                .firstValue("location").orElseThrow();

        // the task is listed while it runs, and in the worker history when it has ended
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(30);
        boolean found = false;
        while (!found && System.nanoTime() < deadline) {
            found = client.get("/health").expect200Ok().body().contains(name);
            if (!found) {
                LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(100));
            }
        }
        assertTrue(found, "the health report names the specification by its name");
        // the answer names the task it started, by the id the health report gives it
        assertTrue(location.matches("/tasks/[0-9a-f-]{36}"), location);
        assertTrue(client.get("/health").expect200Ok().body().contains(location.substring("/tasks/".length())), location);
    }

    // an id that no task has, whether it is a UUID or not
    @Test
    void thatStoppingATaskThatIsNoneIsRefused() {
        assertEquals(400, client.delete("/tasks/abc").response().statusCode());
        assertEquals(400, client.delete("/tasks/01a26f74-2408-7b03-bb83-a9144b4cb755").response().statusCode());
    }
}
