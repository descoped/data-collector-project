package io.descoped.dc.limits.postgres;

import io.descoped.dc.api.limits.Budget;
import io.descoped.dc.api.limits.HostStateStore;
import io.descoped.dc.api.limits.HostStateStoreProvider;
import io.descoped.dc.api.limits.Lease;
import io.descoped.dc.api.limits.StoredHost;
import io.descoped.dc.testkit.contract.HostStateStoreContract;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.UnaryOperator;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/*
 * The store postgres keeps the contract of every store, and what it keeps outlives it and is seen by a second store on
 * the same database, as another instance of dc opens one. Each test has a schema of its own. It runs against a
 * PostgreSQL 18 that the environment names (CI's service container; locally, a container started as
 * docs/user/operations.md says):
 *
 *   DC_LIMITS_POSTGRES_HOST, DC_LIMITS_POSTGRES_PORT, DC_LIMITS_POSTGRES_USER, DC_LIMITS_POSTGRES_DATABASE and
 *   DC_LIMITS_POSTGRES_PASSWORD
 *
 * Without DC_LIMITS_POSTGRES_HOST the tests are skipped; never an outside service. The password reaches the store as a
 * secret, from a directory of secret files read by the secrets client.
 */
class PostgresHostStateStoreContractTest extends HostStateStoreContract {

    private static final String HOST = System.getenv("DC_LIMITS_POSTGRES_HOST");

    @TempDir
    Path secrets;

    private String schema;

    @BeforeEach
    void freshSchema() throws SQLException, IOException {
        assumeTrue(HOST != null && !HOST.isBlank(), "DC_LIMITS_POSTGRES_HOST names no PostgreSQL to test against");
        schema = "dc_test_" + Long.toUnsignedString(System.nanoTime(), 36);
        Files.writeString(secrets.resolve("password"), env("DC_LIMITS_POSTGRES_PASSWORD", ""),
                StandardCharsets.UTF_8);
        try (Connection connection = connect(); Statement statement = connection.createStatement()) {
            statement.execute("CREATE SCHEMA " + schema);
        }
    }

    @AfterEach
    void dropSchema() throws SQLException {
        if (schema == null) {
            return;
        }
        try (Connection connection = connect(); Statement statement = connection.createStatement()) {
            statement.execute("DROP SCHEMA " + schema + " CASCADE");
        }
    }

    private static String env(String name, String otherwise) {
        String value = System.getenv(name);
        return value == null || value.isBlank() ? otherwise : value;
    }

    private static Connection connect() throws SQLException {
        Properties properties = new Properties();
        properties.setProperty("user", env("DC_LIMITS_POSTGRES_USER", "postgres"));
        properties.setProperty("password", env("DC_LIMITS_POSTGRES_PASSWORD", ""));
        properties.setProperty("sslmode", "disable");
        return DriverManager.getConnection("jdbc:postgresql://" + HOST + ":" + env("DC_LIMITS_POSTGRES_PORT", "5432")
                + "/" + env("DC_LIMITS_POSTGRES_DATABASE", "postgres"), properties);
    }

    private Map<String, String> configuration(int hostsKept) {
        Map<String, String> configuration = new HashMap<>();
        configuration.put("data.collector.limits.postgres.host", HOST);
        configuration.put("data.collector.limits.postgres.port", env("DC_LIMITS_POSTGRES_PORT", "5432"));
        configuration.put("data.collector.limits.postgres.database", env("DC_LIMITS_POSTGRES_DATABASE", "postgres"));
        configuration.put("data.collector.limits.postgres.user", env("DC_LIMITS_POSTGRES_USER", "postgres"));
        configuration.put("data.collector.limits.postgres.schema", schema);
        configuration.put("data.collector.limits.postgres.ssl-mode", "disable");
        configuration.put("data.collector.limits.postgres.password", "password");
        configuration.put("data.collector.limits.postgres.secrets.provider", "mounted");
        configuration.put("data.collector.limits.postgres.secrets.mounted.directory", secrets.toString());
        configuration.put("data.collector.limits.postgres.safe.memory.lock", "preferred");
        configuration.put("data.collector.limits.hosts-kept", Integer.toString(hostsKept));
        return configuration;
    }

    private static HostStateStore open(Map<String, String> configuration) {
        return HostStateStoreProvider.open("postgres", configuration);
    }

    @Override
    protected HostStateStore store(int hostsKept) {
        return open(configuration(hostsKept));
    }

    @Override
    protected void writeForm(HostStateStore store, String host, byte[] form) {
        ((PostgresHostStateStore) store).putForm(host, form);
    }

    @Override
    protected boolean keepsAfterClose() {
        return true;
    }

    @Override
    protected HostStateStore sameStorage(HostStateStore store) {
        return store(10);
    }

    @Test
    void thatTheStoreIsSharedAndFoundByName() {
        try (HostStateStore store = store(10); HostStateStore other = store(10)) {
            assertEquals("postgres", store.name());
            assertTrue(store.shared(), "several instances use it");
            store.save("a.test", new StoredHost(2, null, null, null, null, 0, null, Instant.EPOCH, List.of(), null));
            assertEquals(2, other.load("a.test").orElseThrow().limit(), "another instance reads what one wrote");
        }
    }

    // the tables are versioned: a database whose tables are of another version refuses the start
    @Test
    void thatTablesOfAnotherVersionRefuseTheStart() throws SQLException {
        store(10).close();
        try (Connection connection = connect(); Statement statement = connection.createStatement()) {
            statement.execute("UPDATE " + schema + "." + PostgresHostStateStore.VERSIONS + " SET version = 1");
        }
        IllegalStateException refused = assertThrows(IllegalStateException.class, () -> store(10));
        assertEquals("The tables of the store of host state postgres are of version [1], which this dc does not read"
                + " (2)", refused.getMessage());
    }

    // an instance that waits for a key's row lock while another gives the key back (the row deleted when nothing is left
    // under it) must find the key empty and go on, not fail: the second statement of its update found no row (SQL state
    // 24000) and a run waiting for a refresh token's renewal lock failed (stores-1)
    @Test
    void thatAnUpdateThatWaitsForAKeyThatIsGivenBackGoesOn() throws Exception {
        String key = "refresh-token DrF2Q9TpJhFjeDpCCFnJLH0hL6liQQahK1EK--wmYSA";
        Lease lock = new Lease("one", 0, 0, 0, null, null, null, Instant.now().plusSeconds(120), List.of());
        try (HostStateStore giver = store(10); HostStateStore waiter = store(10)) {
            giver.update(key, budget -> new Budget(null, List.of(lock)));
            CountDownLatch inChange = new CountDownLatch(1);
            CountDownLatch release = new CountDownLatch(1);
            Thread giving = Thread.ofVirtual().start(() -> giver.update(key, budget -> {
                inChange.countDown();
                try {
                    release.await(30, TimeUnit.SECONDS);
                } catch (InterruptedException _) {
                    Thread.currentThread().interrupt();
                }
                return new Budget(null, List.of());
            }));
            try {
                assertTrue(inChange.await(20, TimeUnit.SECONDS), "the first update holds the key's row");

                AtomicReference<Budget> seen = new AtomicReference<>();
                AtomicReference<Throwable> failure = new AtomicReference<>();
                Thread waiting = Thread.ofVirtual().start(() -> {
                    try {
                        waiter.update(key, budget -> {
                            seen.set(budget);
                            return budget;
                        });
                    } catch (Throwable e) {
                        failure.set(e);
                    }
                });
                try {
                    assertTrue(awaitWaitingForARowLock(), "the second update waits for the row's lock");
                } finally {
                    release.countDown();
                }
                waiting.join(Duration.ofSeconds(20));
                giving.join(Duration.ofSeconds(20));

                assertEquals(null, failure.get(), () -> String.valueOf(failure.get()));
                assertEquals(Budget.EMPTY, seen.get(), "it found the key given back");
            } finally {
                release.countDown();
            }
        }
    }

    // whether a statement on the budgets table waits for a lock, within 20 seconds
    private boolean awaitWaitingForARowLock() throws Exception {
        long deadline = System.nanoTime() + Duration.ofSeconds(20).toNanos();
        try (Connection connection = connect(); Statement statement = connection.createStatement()) {
            while (System.nanoTime() < deadline) {
                try (ResultSet rows = statement.executeQuery("SELECT count(*) FROM pg_stat_activity"
                        + " WHERE wait_event_type = 'Lock' AND query LIKE '%dc_host_budgets%'")) {
                    rows.next();
                    if (rows.getInt(1) > 0) {
                        return true;
                    }
                }
                Thread.sleep(20);
            }
        }
        return false;
    }

    // a setting that is missing or not of its form is refused by its key, never its value
    @Test
    void thatABadSettingIsRefusedNamingItsKey() {
        Map<String, String> configuration = configuration(10);
        configuration.put("data.collector.limits.postgres.ssl-mode", "require");
        IllegalArgumentException mode = assertThrows(IllegalArgumentException.class, () -> open(configuration));
        assertEquals("data.collector.limits.postgres.ssl-mode is not verify-full, verify-ca or disable",
                mode.getMessage());
        configuration.put("data.collector.limits.postgres.ssl-mode", "disable");
        configuration.put("data.collector.limits.postgres.host", "db.test/x?password=y");
        IllegalArgumentException host = assertThrows(IllegalArgumentException.class, () -> open(configuration));
        assertEquals("data.collector.limits.postgres.host is not a host name or an address", host.getMessage());
        configuration.put("data.collector.limits.postgres.host", HOST);
        configuration.remove("data.collector.limits.postgres.secrets.provider");
        IllegalArgumentException secret = assertThrows(IllegalArgumentException.class, () -> open(configuration));
        assertEquals("data.collector.limits.postgres.password names a secret, but"
                + " data.collector.limits.postgres.secrets.provider is not set", secret.getMessage());
    }

    // a wrong password fails the start with the SQL state alone: no setting, no password in the message
    @Test
    void thatAWrongPasswordFailsTheStartSayingNothingOfIt() throws IOException {
        Files.writeString(secrets.resolve("password"), "not-the-password", StandardCharsets.UTF_8);
        IllegalStateException refused = assertThrows(IllegalStateException.class, () -> store(10));
        assertTrue(refused.getMessage().startsWith("The store of host state postgres cannot connect (SQL state "),
                refused.getMessage());
        assertFalse(refused.getMessage().contains("not-the-password"));
        assertFalse(refused.getMessage().contains(HOST));
        assertEquals(null, refused.getCause(), "the driver's message names the host and the user");
    }

    // a missing required setting is named by the configurator, by its key
    @Test
    void thatAMissingSettingIsNamedByItsKey() {
        Map<String, String> hostOnly = Map.of("data.collector.limits.postgres.host", "db.test");
        IllegalArgumentException missing = assertThrows(IllegalArgumentException.class, () -> open(hostOnly));
        assertTrue(missing.getMessage().contains("data.collector.limits.postgres.database"), missing.getMessage());
        assertTrue(missing.getMessage().contains("data.collector.limits.postgres.user"), missing.getMessage());
        assertFalse(missing.getMessage().contains("db.test"), "a value is not repeated");
    }

    // fail fast: once the database cannot be reached, every call is refused at once for a lease period, without
    // trying, and calls that come together wait no more than one connection's timeout, not one each; then it is tried
    // again, and works when the database is back
    @Test
    void thatAStoreThatCannotBeReachedRefusesAtOnceForALeasePeriod() throws Exception {
        try (Proxy proxy = new Proxy(HOST, Integer.parseInt(env("DC_LIMITS_POSTGRES_PORT", "5432")))) {
            Map<String, String> configuration = configuration(10);
            configuration.put("data.collector.limits.postgres.host", "127.0.0.1");
            configuration.put("data.collector.limits.postgres.port", Integer.toString(proxy.port()));
            configuration.put("data.collector.limits.postgres.timeout", "PT1S");
            configuration.put("data.collector.limits.lease", "PT2S");
            try (HostStateStore store = open(configuration)) {
                store.save("a.test", new StoredHost(2, null, null, null, null, 0, null, Instant.EPOCH, List.of(), null));

                proxy.cut();
                assertThrows(IllegalStateException.class, () -> store.load("a.test"), "the connection is lost");
                long start = System.nanoTime();
                IllegalStateException refused = assertThrows(IllegalStateException.class,
                        () -> store.load("a.test"));
                assertTrue(refused.getMessage().startsWith("The store of host state postgres cannot be reached"),
                        refused.getMessage());
                assertTrue(System.nanoTime() - start < Duration.ofMillis(200).toNanos(), "refused at once");

                // after the lease period, calls together: one tries (the proxy holds it without an answer until the
                // timeout), the others are refused once it failed, not after a timeout each
                Thread.sleep(2_100);
                List<Thread> calls = new ArrayList<>();
                AtomicInteger failed = new AtomicInteger();
                long together = System.nanoTime();
                for (int i = 0; i < 6; i++) {
                    calls.add(Thread.ofVirtual().start(() -> {
                        try {
                            store.count();
                        } catch (IllegalStateException _) {
                            failed.incrementAndGet();
                        }
                    }));
                }
                for (Thread call : calls) {
                    call.join();
                }
                long took = System.nanoTime() - together;
                assertEquals(6, failed.get());
                assertTrue(took < Duration.ofSeconds(4).toNanos(), "about one timeout, not six: " + took / 1_000_000
                        + " ms");

                proxy.restore();
                Thread.sleep(2_100);
                assertEquals(2, store.load("a.test").orElseThrow().limit(), "back once it can be reached");
            }
        }
    }

    // a read for display (an operator's GET /limits) that cannot reach the database fails alone: it does not start the
    // refusal of calls for a lease period, so the renewer's next update is tried at once and works when the database is
    // back; while the store is in that refusal (an update or a load found the database away), a read is refused at once
    // as every call is
    @Test
    void thatAReadNeverStartsTheRefusalButIsRefusedWhileItHolds() throws Exception {
        try (Proxy proxy = new Proxy(HOST, Integer.parseInt(env("DC_LIMITS_POSTGRES_PORT", "5432")))) {
            Map<String, String> configuration = configuration(10);
            configuration.put("data.collector.limits.postgres.host", "127.0.0.1");
            configuration.put("data.collector.limits.postgres.port", Integer.toString(proxy.port()));
            configuration.put("data.collector.limits.postgres.timeout", "PT1S");
            configuration.put("data.collector.limits.lease", "PT2S");
            try (HostStateStore store = open(configuration)) {
                store.save("a.test", new StoredHost(2, null, null, null, null, 0, null, Instant.EPOCH, List.of(), null));

                // a blip seen by a read: the connection is lost, and the read after it tries to connect and fails; neither
                // is refused for a lease period, so both really tried
                proxy.cut();
                assertThrows(IllegalStateException.class, () -> store.read("a.test"), "the connection is lost");
                IllegalStateException tried = assertThrows(IllegalStateException.class, () -> store.read("a.test"));
                assertFalse(tried.getMessage().startsWith("The store of host state postgres cannot be reached"),
                        "a read tried: " + tried.getMessage());
                proxy.restore();
                assertEquals(2, store.update("a.test", UnaryOperator.identity()).state().limit(),
                        "an update is tried at once, not refused for a lease period by what a read met");
                assertEquals(2, store.read("a.test").state().limit());

                // the store is in its refusal once an update or a load found the database away: a read is refused at once
                proxy.cut();
                assertThrows(IllegalStateException.class, () -> store.load("a.test"), "the connection is lost");
                long start = System.nanoTime();
                IllegalStateException refused = assertThrows(IllegalStateException.class, () -> store.read("a.test"));
                assertTrue(refused.getMessage().startsWith("The store of host state postgres cannot be reached"),
                        refused.getMessage());
                assertTrue(System.nanoTime() - start < Duration.ofMillis(200).toNanos(), "refused at once");

                proxy.restore();
                Thread.sleep(2_100);
                assertEquals(2, store.read("a.test").state().limit(), "read again once the period has passed");
            }
        }
    }

    // a TCP proxy to the database that can be cut: its connections closed, and new ones held without an answer
    private static final class Proxy implements AutoCloseable {
        private final String host;
        private final int port;
        private final ServerSocket server;
        private final List<Socket> open = new CopyOnWriteArrayList<>();
        private final AtomicBoolean cut = new AtomicBoolean();
        private final Thread acceptor;

        Proxy(String host, int port) throws IOException {
            this.host = host;
            this.port = port;
            this.server = new ServerSocket(0, 50, InetAddress.getLoopbackAddress());
            this.acceptor = Thread.ofVirtual().start(this::accept);
        }

        int port() {
            return server.getLocalPort();
        }

        void cut() {
            cut.set(true);
            open.forEach(Proxy::quietly);
            open.clear();
        }

        void restore() {
            open.forEach(Proxy::quietly);
            open.clear();
            cut.set(false);
        }

        private void accept() {
            while (!server.isClosed()) {
                try {
                    Socket client = server.accept();
                    open.add(client);
                    if (cut.get()) {
                        continue; // held open, no answer
                    }
                    Socket upstream = new Socket(host, port);
                    open.add(upstream);
                    Thread.ofVirtual().start(() -> pipe(client, upstream));
                    Thread.ofVirtual().start(() -> pipe(upstream, client));
                } catch (IOException _) {
                    // closed, or the database refused: the client sees its connection end
                }
            }
        }

        private static void pipe(Socket from, Socket to) {
            try {
                from.getInputStream().transferTo(to.getOutputStream());
            } catch (IOException _) {
                // one side closed
            } finally {
                quietly(from);
                quietly(to);
            }
        }

        private static void quietly(Socket socket) {
            try {
                socket.close();
            } catch (IOException _) {
                // closed either way
            }
        }

        @Override
        public void close() throws IOException {
            server.close();
            open.forEach(Proxy::quietly);
            acceptor.interrupt();
        }
    }
}
