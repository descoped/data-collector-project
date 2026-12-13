package io.descoped.dc.limits.postgres;

import io.descoped.dc.api.limits.Budget;
import io.descoped.dc.api.limits.HostStateForm;
import io.descoped.dc.api.limits.HostStateStore;
import io.descoped.dc.api.limits.Lease;
import io.descoped.dc.api.limits.StoredHost;
import io.descoped.safe.Secret;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.sql.Connection;
import java.sql.Driver;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Types;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Properties;
import java.util.ServiceLoader;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.UnaryOperator;
import java.util.stream.Stream;

/**
 * The store of host state {@code postgres}, which several instances of dc share: one table of budgets, keyed by the
 * budget key, each row the host's state in {@link HostStateForm} with when it was written and when its block ends
 * (for the bound and the sweep), and one table of leases, a row per instance of a budget, deleted with its budget,
 * whose allotments of units (on a host's units key) are one value in the form of
 * {@link HostStateForm#writeAllotments}.
 * Every read and write is a short transaction; an {@link #update} locks the budget's row ({@code SELECT ... FOR
 * UPDATE}, the row made first when there is none), so the updates of one key, from every instance, run one after the
 * other. A transaction that PostgreSQL ends for a deadlock or a serialization failure is tried again, at most three
 * times. The store only stores: what a budget and its leases mean is dc's core's.
 * <p>
 * <b>The schema.</b> At its first start on a database the store makes its tables and notes their version
 * ({@value #VERSION}) in a table of its own, under an advisory lock so that two instances that start together do not
 * both make them; a database whose tables are of another version refuses the start.
 * <p>
 * <b>Connections.</b> One connection, used by one transaction at a time, opened when it is first needed and again
 * after one fails, with the timeouts of the settings. A store that cannot be reached fails fast: after a connection
 * cannot be opened, or is lost, every call is refused at once, without trying, for one lease period
 * ({@code data.collector.limits.lease}), and then the next call tries again; so in an outage the host limiter falls
 * to the safe share at once, and no call waits for a timeout behind another. The password is read with the secrets client and kept in its
 * guarded memory; it is a string only while a connection is opened, as the JDBC driver takes it. No setting, no
 * password and no statement's values reach a log or a message of this store.
 */
final class PostgresHostStateStore implements HostStateStore {

    /**
     * The version of the tables this store makes and reads.
     */
    static final int VERSION = 2;

    static final String VERSIONS = "dc_host_limits_version";
    static final String BUDGETS = "dc_host_budgets";
    static final String LEASES = "dc_host_leases";

    private static final Logger LOG = LoggerFactory.getLogger(PostgresHostStateStore.class);
    private static final int TRIES = 3;
    // the advisory lock under which the tables are made: a number of the store's own
    private static final long SCHEMA_LOCK = 0x6463_686f_7374_6c31L;

    private final PostgresSettings settings;
    private final Secret password;
    private final AutoCloseable secrets;
    private final ReentrantLock lock = new ReentrantLock();
    private Connection connection;
    // the JDBC drivers beside this store, found once; read and written under the lock
    private List<Driver> drivers;
    private boolean closed;
    // until when calls are refused without trying, after the database could not be reached; System.nanoTime()
    private volatile long refusedUntil;
    private volatile boolean refusing;

    /**
     * Opens the store: connects, and makes or checks the tables.
     *
     * @param settings the settings
     * @param password the password, or {@code null} for none; the store closes it
     * @param secrets  the secrets client the password came from, or {@code null}; the store closes it
     * @throws IllegalStateException when the database cannot be reached, or its tables are of another version
     */
    PostgresHostStateStore(PostgresSettings settings, Secret password, AutoCloseable secrets) {
        this.settings = settings;
        this.password = password;
        this.secrets = secrets;
        try {
            transaction(this::schema);
        } catch (RuntimeException e) {
            close();
            throw e;
        }
        LOG.info("The store of host state postgres is open, its tables of version {}", VERSION);
    }

    @Override
    public String name() {
        return "postgres";
    }

    @Override
    public boolean shared() {
        return true;
    }

    @Override
    public Optional<StoredHost> load(String key) {
        byte[] form = transaction(connection -> {
            try (PreparedStatement select = connection.prepareStatement(
                    "SELECT form FROM " + BUDGETS + " WHERE budget_key = ?")) {
                select.setString(1, key);
                try (ResultSet row = select.executeQuery()) {
                    return row.next() ? row.getBytes(1) : null;
                }
            }
        });
        return form == null ? Optional.empty() : HostStateForm.read(key, form);
    }

    @Override
    public void save(String key, StoredHost state) {
        putForm(key, HostStateForm.write(state));
    }

    /**
     * Keeps a form as it is given, as a later dc might have written it; the bound holds. One transaction.
     *
     * @param key  the key
     * @param form the form
     */
    void putForm(String key, byte[] form) {
        transaction(connection -> {
            try (PreparedStatement upsert = connection.prepareStatement("INSERT INTO " + BUDGETS
                    + " (budget_key, form, written_millis, block_until_millis) VALUES (?, ?, ?, ?)"
                    + " ON CONFLICT (budget_key) DO UPDATE SET form = EXCLUDED.form,"
                    + " written_millis = EXCLUDED.written_millis, block_until_millis = EXCLUDED.block_until_millis")) {
                upsert.setString(1, key);
                setForm(upsert, 2, form);
                upsert.executeUpdate();
            }
            bound(connection, key);
            return null;
        });
    }

    @Override
    public boolean delete(String key) {
        return transaction(connection -> {
            try (PreparedStatement delete = connection.prepareStatement(
                    "DELETE FROM " + BUDGETS + " WHERE budget_key = ?")) {
                delete.setString(1, key);
                return delete.executeUpdate() > 0;
            }
        });
    }

    @Override
    public List<String> hosts() {
        List<String> hosts = transaction(connection -> {
            List<String> keys = new ArrayList<>();
            try (Statement select = connection.createStatement();
                 ResultSet rows = select.executeQuery("SELECT budget_key FROM " + BUDGETS
                         + " WHERE form IS NOT NULL")) {
                while (rows.next()) {
                    keys.add(rows.getString(1));
                }
            }
            return keys;
        });
        hosts.sort(null);
        return hosts;
    }

    @Override
    public int count() {
        return transaction(connection -> {
            try (Statement select = connection.createStatement();
                 ResultSet rows = select.executeQuery("SELECT count(*) FROM " + BUDGETS + " WHERE form IS NOT NULL")) {
                rows.next();
                return (int) Math.min(Integer.MAX_VALUE, rows.getLong(1));
            }
        });
    }

    @Override
    public int deleteStale(Instant writtenBefore, Instant now) {
        return transaction(connection -> {
            try (PreparedStatement delete = connection.prepareStatement("DELETE FROM " + BUDGETS
                    + " WHERE written_millis IS NOT NULL AND written_millis < ?"
                    + " AND (block_until_millis IS NULL OR block_until_millis <= ?)")) {
                delete.setLong(1, millis(writtenBefore));
                delete.setLong(2, millis(now));
                return delete.executeUpdate();
            }
        });
    }

    @Override
    public Budget update(String key, UnaryOperator<Budget> change) {
        return transaction(connection -> {
            // the row is made and locked in one statement: a row another instance deletes meanwhile (the key given back)
            // is made again, where a lock taken after an insert that did nothing found no row
            byte[] form;
            try (PreparedStatement lock = connection.prepareStatement("INSERT INTO " + BUDGETS
                    + " (budget_key) VALUES (?) ON CONFLICT (budget_key) DO UPDATE SET budget_key = EXCLUDED.budget_key"
                    + " RETURNING form")) {
                lock.setString(1, key);
                try (ResultSet row = lock.executeQuery()) {
                    row.next();
                    form = row.getBytes(1);
                }
            }
            StoredHost state = form == null ? null : HostStateForm.read(key, form).orElse(null);
            Budget changed = change.apply(new Budget(state, leases(connection, key)));
            if (changed.state() != null) {
                try (PreparedStatement write = connection.prepareStatement("UPDATE " + BUDGETS
                        + " SET form = ?, written_millis = ?, block_until_millis = ? WHERE budget_key = ?")) {
                    setForm(write, 1, HostStateForm.write(changed.state()));
                    write.setString(4, key);
                    write.executeUpdate();
                }
            }
            try (PreparedStatement delete = connection.prepareStatement(
                    "DELETE FROM " + LEASES + " WHERE budget_key = ?")) {
                delete.setString(1, key);
                delete.executeUpdate();
            }
            insertLeases(connection, key, changed.leases());
            if (changed.state() == null && form == null && changed.leases().isEmpty()) {
                // nothing kept under the key: no row is left for it
                try (PreparedStatement delete = connection.prepareStatement(
                        "DELETE FROM " + BUDGETS + " WHERE budget_key = ?")) {
                    delete.setString(1, key);
                    delete.executeUpdate();
                }
            }
            if (changed.state() != null && form == null) {
                bound(connection, key);
            }
            return new Budget(changed.state() != null ? changed.state() : state, changed.leases());
        });
    }

    // for display: refused at once while the store is in its fast-fail period, like every call, and a failure of its own
    // never starts that period (only an update, a load or another call that fails does)
    @Override
    public Budget read(String key) {
        return transaction(connection -> {
            // one snapshot for the state and the leases, and no write: a read never takes a row's lock
            try (Statement mode = connection.createStatement()) {
                mode.execute("SET TRANSACTION ISOLATION LEVEL REPEATABLE READ READ ONLY");
            }
            byte[] form;
            try (PreparedStatement select = connection.prepareStatement(
                    "SELECT form FROM " + BUDGETS + " WHERE budget_key = ?")) {
                select.setString(1, key);
                try (ResultSet row = select.executeQuery()) {
                    form = row.next() ? row.getBytes(1) : null;
                }
            }
            StoredHost state = form == null ? null : HostStateForm.read(key, form).orElse(null);
            return new Budget(state, leases(connection, key));
        }, false);
    }

    @Override
    public void close() {
        lock.lock();
        try {
            if (closed) {
                return;
            }
            closed = true;
            disconnect();
            if (password != null) {
                password.close();
            }
            if (secrets != null) {
                try {
                    secrets.close();
                } catch (Exception e) {
                    LOG.warn("The secrets client of the store of host state postgres did not close: {}",
                            e.getClass().getSimpleName());
                }
            }
        } finally {
            lock.unlock();
        }
    }

    // makes the tables at the first start, under an advisory lock, or checks their version
    private Void schema(Connection connection) throws SQLException {
        try (Statement statement = connection.createStatement()) {
            statement.execute("SELECT pg_advisory_xact_lock(" + SCHEMA_LOCK + ")");
            statement.execute("CREATE TABLE IF NOT EXISTS " + VERSIONS + " (version integer NOT NULL)");
            List<Integer> versions = new ArrayList<>();
            try (ResultSet rows = statement.executeQuery("SELECT version FROM " + VERSIONS)) {
                while (rows.next()) {
                    versions.add(rows.getInt(1));
                }
            }
            if (!versions.isEmpty() && !versions.equals(List.of(VERSION))) {
                throw new IllegalStateException("The tables of the store of host state postgres are of version "
                        + versions + ", which this dc does not read (" + VERSION + ")");
            }
            statement.execute("CREATE TABLE IF NOT EXISTS " + BUDGETS + " (budget_key text PRIMARY KEY,"
                    + " form bytea, written_millis bigint, block_until_millis bigint)");
            statement.execute("CREATE TABLE IF NOT EXISTS " + LEASES + " (budget_key text NOT NULL REFERENCES "
                    + BUDGETS + " (budget_key) ON DELETE CASCADE, instance text NOT NULL, share integer NOT NULL,"
                    + " parts integer NOT NULL, used integer NOT NULL, wants integer, at_once integer,"
                    + " spacing_nanos bigint, expires_millis bigint NOT NULL, allotments bytea,"
                    + " PRIMARY KEY (budget_key, instance))");
            if (versions.isEmpty()) {
                statement.execute("INSERT INTO " + VERSIONS + " (version) VALUES (" + VERSION + ")");
            }
        }
        return null;
    }

    private static List<Lease> leases(Connection connection, String key) throws SQLException {
        List<Lease> leases = new ArrayList<>();
        try (PreparedStatement select = connection.prepareStatement("SELECT instance, share, parts, used, wants,"
                + " at_once, spacing_nanos, expires_millis, allotments FROM " + LEASES
                + " WHERE budget_key = ? ORDER BY instance")) {
            select.setString(1, key);
            try (ResultSet rows = select.executeQuery()) {
                while (rows.next()) {
                    long spacing = rows.getLong(7);
                    Duration spaced = rows.wasNull() ? null : Duration.ofNanos(spacing);
                    leases.add(new Lease(rows.getString(1), rows.getInt(2), rows.getInt(3), rows.getInt(4),
                            integer(rows, 5), integer(rows, 6), spaced, Instant.ofEpochMilli(rows.getLong(8)),
                            HostStateForm.readAllotments(key, rows.getBytes(9))));
                }
            }
        }
        return leases;
    }

    private static void insertLeases(Connection connection, String key, List<Lease> leases) throws SQLException {
        if (leases.isEmpty()) {
            return;
        }
        try (PreparedStatement insert = connection.prepareStatement("INSERT INTO " + LEASES + " (budget_key,"
                + " instance, share, parts, used, wants, at_once, spacing_nanos, expires_millis, allotments)"
                + " VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)")) {
            for (Lease lease : leases) {
                insert.setString(1, key);
                insert.setString(2, lease.instance());
                insert.setInt(3, lease.share());
                insert.setInt(4, lease.parts());
                insert.setInt(5, lease.used());
                setInteger(insert, 6, lease.wants());
                setInteger(insert, 7, lease.atOnce());
                if (lease.spacing() == null) {
                    insert.setNull(8, Types.BIGINT);
                } else {
                    insert.setLong(8, lease.spacing().toNanos());
                }
                insert.setLong(9, millis(lease.expires()));
                if (lease.allotments().isEmpty()) {
                    insert.setNull(10, Types.BINARY);
                } else {
                    insert.setBytes(10, HostStateForm.writeAllotments(lease.allotments()));
                }
                insert.addBatch();
            }
            insert.executeBatch();
        }
    }

    // drops the budgets written longest ago, one whose form this dc does not read first, never the one just kept nor
    // one with a live lease (instances share it now), until the bound holds or none is left to drop
    private void bound(Connection connection, String kept) throws SQLException {
        long count;
        try (Statement statement = connection.createStatement();
             ResultSet row = statement.executeQuery("SELECT count(*) FROM " + BUDGETS + " WHERE form IS NOT NULL")) {
            row.next();
            count = row.getLong(1);
        }
        long over = count - settings.hostsKept();
        if (over <= 0) {
            return;
        }
        try (PreparedStatement delete = connection.prepareStatement("DELETE FROM " + BUDGETS
                + " WHERE budget_key IN (SELECT b.budget_key FROM " + BUDGETS + " b WHERE b.form IS NOT NULL"
                + " AND b.budget_key <> ? AND NOT EXISTS (SELECT 1 FROM " + LEASES + " l WHERE l.budget_key ="
                + " b.budget_key AND l.expires_millis > ?) ORDER BY b.written_millis ASC NULLS FIRST, b.budget_key"
                + " LIMIT ?)")) {
            delete.setString(1, kept);
            delete.setLong(2, Instant.now().toEpochMilli());
            delete.setLong(3, over);
            delete.executeUpdate();
        }
    }

    // the form, when it was written and until when it is kept whatever its age (its block, the hold of its budgets),
    // from parameter index on
    private static void setForm(PreparedStatement statement, int index, byte[] form) throws SQLException {
        statement.setBytes(index, form);
        Optional<Instant> written = HostStateForm.written(form);
        if (written.isPresent()) {
            statement.setLong(index + 1, millis(written.get()));
        } else {
            statement.setNull(index + 1, Types.BIGINT);
        }
        Optional<Instant> until = HostStateForm.keptUntil(form);
        if (until.isPresent()) {
            statement.setLong(index + 2, millis(until.get()));
        } else {
            statement.setNull(index + 2, Types.BIGINT);
        }
    }

    private static void setInteger(PreparedStatement statement, int index, Integer value) throws SQLException {
        if (value == null) {
            statement.setNull(index, Types.INTEGER);
        } else {
            statement.setInt(index, value);
        }
    }

    private static Integer integer(ResultSet rows, int index) throws SQLException {
        int value = rows.getInt(index);
        return rows.wasNull() ? null : value;
    }

    private static long millis(Instant instant) {
        try {
            return instant.toEpochMilli();
        } catch (ArithmeticException _) {
            return instant.isBefore(Instant.EPOCH) ? Long.MIN_VALUE : Long.MAX_VALUE;
        }
    }

    /**
     * Work in one transaction.
     *
     * @param <T> what it gives
     */
    @FunctionalInterface
    interface Work<T> {
        /**
         * Does the work.
         *
         * @param connection the connection, in a transaction
         * @return what it gives
         * @throws SQLException when a statement fails
         */
        T on(Connection connection) throws SQLException;
    }

    // runs work in one transaction on the store's connection, one at a time; a deadlock or a serialization failure is
    // tried again; a failure of the database is an IllegalStateException that says what failed, never a value; an
    // exception the work throws itself (a change) rolls back and reaches the caller as it is
    private <T> T transaction(Work<T> work) {
        return transaction(work, true);
    }

    // starts: whether a failure to reach the database starts the refusal of calls for a lease period (the renewer's
    // updates and every other call are then refused at once); a read for display (read) never does, so a blip seen by
    // an operator's GET cannot make the instance hold the safe share. A read is refused while that period of another
    // call runs, as every call is, so it never waits a connection's timeout on an outage already known
    private <T> T transaction(Work<T> work, boolean starts) {
        refuseWhileUnreachable();
        lock.lock();
        try {
            if (closed) {
                throw new IllegalStateException("The store of host state postgres is closed");
            }
            // another call may have found it unreachable while this one waited for the connection
            refuseWhileUnreachable();
            for (int tried = 1; ; tried++) {
                Connection on = connection(starts);
                try {
                    T done = work.on(on);
                    on.commit();
                    return done;
                } catch (SQLException e) {
                    rollback(on);
                    String state = e.getSQLState();
                    boolean again = "40001".equals(state) || "40P01".equals(state);
                    if (!again || tried >= TRIES) {
                        if (state == null || state.startsWith("08")) {
                            disconnect();
                            if (starts) {
                                unreachable();
                            }
                        }
                        // the driver's message may name a setting: only its SQL state is said
                        throw new IllegalStateException("The store of host state postgres failed (SQL state "
                                + state + ")");
                    }
                } catch (RuntimeException | Error e) {
                    rollback(on);
                    throw e;
                }
            }
        } finally {
            lock.unlock();
        }
    }

    private Connection connection(boolean starts) {
        try {
            if (connection != null && !connection.isClosed()) {
                return connection;
            }
        } catch (SQLException _) {
            disconnect();
        }
        Properties properties = settings.properties();
        try {
            connection = password == null ? connect(settings.url(), properties)
                    : password.withChars(chars -> {
                        Properties withPassword = new Properties();
                        withPassword.putAll(properties);
                        withPassword.setProperty("password", new String(chars));
                        try {
                            return connect(settings.url(), withPassword);
                        } catch (SQLException e) {
                            throw new Unreachable(e);
                        }
                    });
            connection.setAutoCommit(false);
            return connection;
        } catch (SQLException | Unreachable e) {
            disconnect();
            if (starts) {
                unreachable();
            }
            SQLException cause = e instanceof Unreachable unreachable ? unreachable.cause() : (SQLException) e;
            // the driver's message names the host and the user: only its SQL state is said
            throw new IllegalStateException("The store of host state postgres cannot connect (SQL state "
                    + cause.getSQLState() + ")");
        }
    }

    // the JDBC driver of PostgreSQL, looked up here and not by DriverManager, which loads drivers with the thread's
    // context class loader and gives one only to a caller whose loader can load its class, so a driver in a plug-in's
    // folder is not found by it, nor dc's own driver from a plug-in. This module's layer and its parents have a driver
    // on a module path (dc's, or the plug-in's own); its class loader has one on a class path
    private Connection connect(String url, Properties properties) throws SQLException {
        if (drivers == null) {
            drivers = findDrivers();
        }
        for (Driver driver : drivers) {
            Connection opened = driver.connect(url, properties);
            if (opened != null) {
                return opened;
            }
        }
        throw new IllegalStateException("The store of host state postgres has no JDBC driver of PostgreSQL beside it");
    }

    private static List<Driver> findDrivers() {
        Module module = PostgresHostStateStore.class.getModule();
        Stream<ServiceLoader.Provider<Driver>> found =
                ServiceLoader.load(Driver.class, PostgresHostStateStore.class.getClassLoader()).stream();
        if (module.getLayer() != null) {
            found = Stream.concat(ServiceLoader.load(module.getLayer(), Driver.class).stream(), found);
        }
        return found.map(ServiceLoader.Provider::get).toList();
    }

    // refuses a call at once while the database could not be reached a lease period ago or less
    private void refuseWhileUnreachable() {
        if (refusing && System.nanoTime() - refusedUntil < 0) {
            throw new IllegalStateException("The store of host state postgres cannot be reached: it is tried again a"
                    + " lease period after it failed");
        }
    }

    // the database could not be reached: calls are refused for a lease period
    private void unreachable() {
        refusedUntil = System.nanoTime() + settings.pause().toNanos();
        refusing = true;
    }

    private void rollback(Connection on) {
        try {
            on.rollback();
        } catch (SQLException _) {
            disconnect();
        }
    }

    private void disconnect() {
        if (connection == null) {
            return;
        }
        try {
            connection.close();
        } catch (SQLException _) {
            // it is gone either way
        }
        connection = null;
    }

    // an SQLException out of the password's callback
    private static final class Unreachable extends RuntimeException {
        private static final long serialVersionUID = 1L;

        private final transient SQLException cause;

        Unreachable(SQLException cause) {
            super(null, null, false, false);
            this.cause = cause;
        }

        SQLException cause() {
            return cause;
        }
    }
}
