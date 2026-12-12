package io.descoped.dc.server.limits;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.descoped.config.DynamicConfiguration;
import io.descoped.dc.api.limits.Allotment;
import io.descoped.dc.api.limits.Budget;
import io.descoped.dc.api.limits.HostStateStore;
import io.descoped.dc.api.limits.Lease;
import io.descoped.dc.api.limits.Spent;
import io.descoped.dc.api.limits.StoredHost;
import io.descoped.dc.core.health.HostLimits;
import io.descoped.dc.server.db.LmdbEnvironment;
import io.descoped.dc.test.client.TestClient;
import io.descoped.dc.test.server.TestServer;
import io.descoped.dc.testkit.simulator.ScriptedSource;
import io.descoped.dc.testkit.simulator.SourceHost;
import io.descoped.dc.testkit.simulator.ScriptedSource.Answer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.AutoClose;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.locks.LockSupport;
import java.util.function.Predicate;
import java.util.function.UnaryOperator;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/*
 * How a host's budgets are shared, as the operator reads it through GET /limits and GET /limits/<host>: the server's
 * limiter on a store several instances share (a store of this test's own, in memory), with a second instance that holds
 * 30 of the host's 100 units spent and an allotment of 70 more, which is all a renewal can grant of the 70 left (a
 * grant is at most two lease periods at the budget's rate and a burst), so that no unit is free even for the floor
 * every live lease is owed, and this instance's first request waits. The answer says the store is shared, this instance's egress, for the budget this instance's
 * allotment (none granted) and what the store keeps (the count, the other instance's allotment, nothing unallotted),
 * and a store that cannot be read for the host is shown as not read, with what this instance holds. The host is
 * shared.test, mapped to a scripted source on a host of the test's own.
 */
class LimitsSharesTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String HOST = "shared.test";
    private static final String UNITS = "units " + HOST;
    private static final Duration LEASE = Duration.ofMillis(200);

    // the scripted source, on a host of the test's own, closed after it
    private final ScriptedSource source = new ScriptedSource();
    @AutoClose
    private final SourceHost host = SourceHost.start().serve(ScriptedSource.NAME, source);
    private final SharedStore store = new SharedStore();
    private Path location;
    private TestServer server;
    private TestClient client;

    // a store several instances of dc may use, in memory, that can be made to fail as a database that cannot be reached
    static final class SharedStore implements HostStateStore {
        private final Map<String, StoredHost> states = new TreeMap<>();
        private final Map<String, List<Lease>> leases = new HashMap<>();
        private final AtomicBoolean down = new AtomicBoolean();

        @Override
        public String name() {
            return "shared-in-memory";
        }

        @Override
        public boolean shared() {
            return true;
        }

        @Override
        public synchronized Optional<StoredHost> load(String key) {
            reach();
            return Optional.ofNullable(states.get(key));
        }

        @Override
        public synchronized void save(String key, StoredHost state) {
            reach();
            states.put(key, state);
        }

        @Override
        public synchronized boolean delete(String key) {
            reach();
            boolean leased = leases.remove(key) != null;
            return states.remove(key) != null || leased;
        }

        @Override
        public synchronized List<String> hosts() {
            reach();
            return new ArrayList<>(states.keySet());
        }

        @Override
        public synchronized int count() {
            reach();
            return states.size();
        }

        @Override
        public synchronized int deleteStale(Instant writtenBefore, Instant now) {
            reach();
            return 0;
        }

        @Override
        public synchronized Budget update(String key, UnaryOperator<Budget> change) {
            reach();
            Budget changed = change.apply(budget(key));
            if (changed.state() != null) {
                states.put(key, changed.state());
            }
            if (changed.leases().isEmpty()) {
                leases.remove(key);
            } else {
                leases.put(key, changed.leases());
            }
            return budget(key);
        }

        @Override
        public synchronized Budget read(String key) {
            reach();
            return budget(key);
        }

        private Budget budget(String key) {
            return new Budget(states.get(key), leases.getOrDefault(key, List.of()));
        }

        @Override
        public void close() {
            // nothing held
        }

        private void reach() {
            if (down.get()) {
                throw new IllegalStateException("the database cannot be reached");
            }
        }
    }

    @BeforeEach
    void before() {
        source.reset();
        location = Path.of("target", "limits-shares-test", Long.toString(System.nanoTime())).toAbsolutePath();
        LmdbEnvironment.removePath(location);
    }

    @AfterEach
    void after() {
        HostLimits.releaseStore(store);
        if (server != null) {
            server.stop();
        }
        source.reset();
    }

    private void start() {
        int port = freePort();
        DynamicConfiguration configuration = DynamicConfiguration.builder()
                .value("data.collector.content.store", "rawdata")
                .value("rawdata.client.provider", "memory")
                .value("data.collector.server.host", "127.0.0.1")
                // a spent budget of an hour is waited for, not a reason to end the run
                .value("data.collector.limits.budget-wait", "PT3H")
                .value("data.collector.integrityCheck.database.location", location.toString())
                .value("data.collector.http.hostMapping", "https://" + HOST + "=" + host.url(ScriptedSource.NAME))
                .build();
        server = new TestServer(configuration, port);
        server.start();
        client = TestClient.create(server);
    }

    private static int freePort() {
        try (ServerSocket socket = new ServerSocket(0, 0, InetAddress.getLoopbackAddress())) {
            return socket.getLocalPort();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static JsonNode json(String text) {
        try {
            return JSON.readTree(text);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    // another instance of dc on the store: 30 units counted in the hour, and 70 more in its live allotment
    private void anotherInstance() {
        Instant now = Instant.now();
        long minute = Duration.ofMinutes(1).toMillis();
        Instant first = Instant.ofEpochMilli(Math.floorDiv(now.toEpochMilli(), minute) * minute - minute);
        store.update(UNITS, budget -> new Budget(new StoredHost(1, null, null, null, null, 0, null, now,
                List.of(new Spent(Duration.ofHours(1), false, first, Duration.ofMinutes(1), List.of(30L), null, null,
                        null)), null),
                List.of(new Lease("another-instance", 0, 0, 0, null, null, null, now.plus(Duration.ofHours(1)),
                        List.of(new Allotment(Duration.ofHours(1), false, 70, 0, null, null, 0))))));
    }

    private static String task(String id) {
        return """
                specification %s "a host with a budget of 100 units an hour" {
                  uses api 1, jq 1
                  topic "%s"
                  source "https://%s" {
                    limits {
                      budget 100 per 1h
                    }
                  }

                  get list "/items" {
                  }
                }
                """.formatted(id, id, HOST);
    }

    private JsonNode await(Predicate<JsonNode> condition, String what) {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(30);
        JsonNode last = null;
        while (System.nanoTime() < deadline) {
            var answer = client.get("/limits/" + HOST);
            if (answer.response().statusCode() == 200) {
                last = json(answer.body());
                if (condition.test(last)) {
                    return last;
                }
            }
            LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(50));
        }
        throw new AssertionError(what + ": " + last);
    }

    @Test
    @Timeout(120)
    void thatTheSharesOfAHostAreShownAndAnUnreadableStoreIsToo() {
        source.script(request -> Answer.json("{}"));
        start();
        HostLimits.useStore(store, Duration.ofDays(7), "nat-east", LEASE);
        anotherInstance();
        client.put("/tasks", task("shares-first")).expect201Created();

        // the first request waits: the other instance holds what is not counted
        JsonNode host = await(each -> each.get("budgets").size() == 1
                && !each.get("budgets").get(0).get("allotment").get("renewedAgoMillis").isNull()
                && !each.get("budgets").get(0).get("store").isNull(), "the budget is shown with its shares");
        assertEquals(List.of("host", "limit", "inFlight", "waiting", "spacingMillis", "pauseMillis", "block", "tasks",
                "tasksEnded", "ceiling", "stored", "share", "instances", "fallback", "shared", "egress", "storeRead",
                "budgets"), names(host));
        assertTrue(host.get("shared").booleanValue());
        assertEquals("nat-east", host.get("egress").textValue());
        assertTrue(host.get("storeRead").booleanValue());

        JsonNode budget = host.get("budgets").get(0);
        assertEquals("1h", budget.get("window").textValue());
        assertFalse(budget.get("fixed").booleanValue());
        assertEquals(100, budget.get("units").intValue());
        assertEquals(List.of("window", "fixed", "units", "spent", "left", "renewsInMillis", "sourceLeft",
                "heldForMillis", "allotment", "store"), names(budget));
        JsonNode allotment = budget.get("allotment");
        assertEquals(List.of("granted", "spent", "left", "renewedAgoMillis", "expiresInMillis"), names(allotment));
        assertEquals(0, allotment.get("granted").intValue(), "nothing is left for this instance: " + host);
        assertEquals(0, allotment.get("left").intValue());
        assertTrue(allotment.get("expiresInMillis").longValue() > 0, allotment::toString);
        JsonNode kept = budget.get("store");
        assertEquals(List.of("counted", "ended", "others", "othersGranted", "unallotted"), names(kept));
        assertEquals(30, kept.get("counted").intValue());
        assertEquals(0, kept.get("ended").intValue());
        assertEquals(1, kept.get("others").intValue());
        assertEquals(70, kept.get("othersGranted").intValue());
        assertEquals(0, kept.get("unallotted").intValue(), "100 less 30 counted, 70 held by the other");

        // the listing gives the host with the same shares
        JsonNode listed = null;
        for (JsonNode each : json(client.get("/limits").expect200Ok().body()).get("hosts")) {
            if (HOST.equals(each.get("host").textValue())) {
                listed = each;
            }
        }
        assertNotNull(listed, "GET /limits lists the host");
        assertEquals(70, listed.get("budgets").get(0).get("store").get("othersGranted").intValue());
        assertFalse(listed.toString().contains("/items"), "no URL");

        // the store cannot be read: the answer says so, with what this instance holds, and fails nothing
        store.down.set(true);
        JsonNode unread = await(each -> !each.get("storeRead").isNull() && !each.get("storeRead").booleanValue(),
                "the store is shown as not read");
        assertTrue(unread.get("shared").booleanValue());
        assertEquals("nat-east", unread.get("egress").textValue());
        assertEquals(1, unread.get("budgets").size(), "what this instance holds is still shown");
        assertTrue(unread.get("budgets").get(0).get("store").isNull());
        assertFalse(unread.get("budgets").get(0).get("allotment").isNull());
        store.down.set(false);
        await(each -> each.get("storeRead").booleanValue(), "the store is read again");
        assertEquals(200, client.get("/limits").response().statusCode());
    }

    // the server's own store is not shared: the answer says so and shows the budget whole, as a task that waits for a
    // unit of it holds it
    @Test
    @Timeout(120)
    void thatAStoreThatIsNotSharedShowsTheBudgetWhole() {
        source.script(request -> "/items".equals(request.path()) ? Answer.json("{\"items\":[{\"id\":1},{\"id\":2}]}")
                : Answer.json("{}"));
        start();
        client.put("/tasks", """
                specification shares-alone "a host with a budget of one unit an hour" {
                  uses api 1, jq 1
                  topic "shares-alone"
                  source "https://%s" {
                    limits {
                      budget 1 per 1h
                    }
                  }

                  get list "/items" {
                    items jq '.items[]' key jq '.id' {
                      call doc(id = jq '.id')
                    }
                  }

                  get doc(id) "/docs/${id}" {
                  }
                }
                """.formatted(HOST)).expect201Created();

        JsonNode host = await(each -> each.get("budgets").size() == 1
                && each.get("budgets").get(0).get("spent").intValue() == 1, "the first request spent the unit");
        assertFalse(host.get("shared").booleanValue());
        assertTrue(host.get("egress").isNull());
        assertTrue(host.get("storeRead").isNull());
        JsonNode budget = host.get("budgets").get(0);
        assertEquals(1, budget.get("units").intValue());
        assertEquals(0, budget.get("left").intValue(), "the next request waits for the window");
        assertTrue(budget.get("allotment").isNull(), "this instance holds the whole budget");
        assertTrue(budget.get("store").isNull());
        // the unit is spent as the request starts, before the source has it: the source's count is awaited, not read
        // at once. Only the first request is sent: the next waits for the window
        awaitRequests(1);
        assertEquals(1, source.requests().size());
    }

    private void awaitRequests(int count) {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(30);
        while (source.requests().size() < count && System.nanoTime() < deadline) {
            LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(20));
        }
    }

    private static List<String> names(JsonNode node) {
        List<String> names = new ArrayList<>();
        node.fieldNames().forEachRemaining(names::add);
        return names;
    }
}
