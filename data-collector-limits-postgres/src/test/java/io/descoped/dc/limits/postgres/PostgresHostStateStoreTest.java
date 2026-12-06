package io.descoped.dc.limits.postgres;

import io.descoped.dc.api.limits.HostStateStore;
import io.descoped.dc.api.limits.HostStateStoreInitializer;
import io.descoped.dc.api.limits.StoredHost;
import io.descoped.dc.test.limits.HostStateStoreContract;
import io.descoped.service.provider.api.ProviderConfigurator;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.Properties;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/*
 * The store postgres keeps the contract of every store, and what it keeps outlives it and is seen by a second store on
 * the same database, as another instance of dc opens one. Each test has a schema of its own. It runs against a
 * PostgreSQL 18 that the environment names (CI's service container; locally, a container started as
 * docs/administration.md says):
 *
 *   DC_LIMITS_POSTGRES_HOST, DC_LIMITS_POSTGRES_PORT, DC_LIMITS_POSTGRES_USER, DC_LIMITS_POSTGRES_DATABASE and
 *   DC_LIMITS_POSTGRES_PASSWORD
 *
 * Without DC_LIMITS_POSTGRES_HOST the tests are skipped; never an outside service. The password reaches the store as a
 * secret, from a directory of secret files read by the secrets client.
 */
class PostgresHostStateStoreTest extends HostStateStoreContract {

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
        configuration.put("data.collector.limits.postgres.secrets.memory.lock", "preferred");
        configuration.put("data.collector.limits.hosts-kept", Integer.toString(hostsKept));
        return configuration;
    }

    private static HostStateStore open(Map<String, String> configuration) {
        return ProviderConfigurator.configure(HostStateStoreInitializer.class, "postgres", configuration);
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
            store.save("a.test", new StoredHost(2, null, null, null, null, 0, null, Instant.EPOCH));
            assertEquals(2, other.load("a.test").orElseThrow().limit(), "another instance reads what one wrote");
        }
    }

    // the tables are versioned: a database whose tables are of another version refuses the start
    @Test
    void thatTablesOfAnotherVersionRefuseTheStart() throws SQLException {
        store(10).close();
        try (Connection connection = connect(); Statement statement = connection.createStatement()) {
            statement.execute("UPDATE " + schema + "." + PostgresHostStateStore.VERSIONS + " SET version = 2");
        }
        IllegalStateException refused = assertThrows(IllegalStateException.class, () -> store(10));
        assertEquals("The tables of the store of host state postgres are of version [2], which this dc does not read"
                + " (1)", refused.getMessage());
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
}
