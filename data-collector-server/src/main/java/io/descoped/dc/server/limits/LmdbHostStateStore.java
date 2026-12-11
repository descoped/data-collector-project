package io.descoped.dc.server.limits;

import io.descoped.config.DynamicConfiguration;
import io.descoped.dc.api.limits.Budget;
import io.descoped.dc.api.limits.HostStateForm;
import io.descoped.dc.api.limits.HostStateStore;
import io.descoped.dc.api.limits.Lease;
import io.descoped.dc.api.limits.StoredHost;
import io.descoped.dc.server.db.LmdbEnvironment;
import io.descoped.dc.server.db.SequenceDbHelper;
import org.lmdbjava.CursorIterable;
import org.lmdbjava.Dbi;
import org.lmdbjava.Env;
import org.lmdbjava.LmdbNativeException;
import org.lmdbjava.Txn;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.function.UnaryOperator;

import static org.lmdbjava.DbiFlags.MDB_CREATE;

/**
 * The server's store of host state ({@code local}): one LMDB database {@code host-limits}, keyed by the host name in
 * UTF-8, each value the host's state in {@link HostStateForm}, and one database {@code host-leases} beside it, each value
 * the leases of the budget in the form of {@link HostStateForm#writeLeases}. It lives in an environment of its own,
 * {@code _host-limits} under the directory of the integrity check's indexes
 * ({@code data.collector.integrityCheck.database.location}): a name no topic can have, so no integrity check removes
 * it. Every save, update, delete and sweep is one write transaction, committed to disk before it returns; at most
 * {@code data.collector.limits.hosts-kept} hosts are kept (10 000), the one written longest ago dropped first.
 * <p>
 * LMDB ties a transaction to the thread that began it, and a virtual thread may move between carriers: so every read
 * and write runs on one platform thread of the store's own, and the caller waits for it (a wait that is interrupted
 * goes on to the end of the write, then keeps the interrupt). One process opens one directory once: a second server in
 * the JVM on the same directory (tests) shares the store, which is closed when the last of them closes it.
 */
public final class LmdbHostStateStore implements HostStateStore {

    /**
     * The directory of the store under the directory of the indexes.
     */
    static final String DIRECTORY = "_host-limits";
    /**
     * The database of the store.
     */
    static final String DATABASE = "host-limits";
    /**
     * The database of the leases.
     */
    static final String LEASES = "host-leases";
    /**
     * The most hosts kept.
     */
    static final String HOSTS_KEPT_KEY = "data.collector.limits.hosts-kept";

    // the stores open in this process, by directory: guarded by itself
    private static final Map<Path, LmdbHostStateStore> OPEN = new HashMap<>();

    private final Path directory;
    private final int hostsKept;
    private final ExecutorService thread;
    private final LmdbEnvironment environment;
    private final Dbi<ByteBuffer> db;
    private final Dbi<ByteBuffer> leases;
    // the servers that use it: guarded by OPEN
    private int users;

    private LmdbHostStateStore(DynamicConfiguration configuration, Path location, Path directory, int hostsKept) {
        this.directory = directory;
        this.hostsKept = hostsKept;
        this.thread = Executors.newSingleThreadExecutor(Thread.ofPlatform().name("dc-host-limits-store")
                .daemon(true).factory());
        try {
            this.environment = onThread(() -> LmdbEnvironment.named(configuration, location, DIRECTORY, DATABASE));
            this.db = onThread(environment::open);
            this.leases = onThread(() -> environment.env().openDbi(LEASES, MDB_CREATE));
        } catch (LmdbNativeException e) {
            thread.shutdownNow();
            throw damaged(e) ? unreadable(e) : e;
        } catch (RuntimeException e) {
            thread.shutdownNow();
            throw e;
        }
    }

    // whether LMDB says the database itself is damaged; an error of the system (a volume it may not write, a full
    // disk, a read-only file system), a full map or a full reader table leaves the store whole, so it fails as it is,
    // never with advice to remove the store and its blocks in force
    static boolean damaged(LmdbNativeException e) {
        return e instanceof Env.FileInvalidException || e instanceof Env.VersionMismatchException
                || e instanceof LmdbNativeException.PageCorruptedException
                || e instanceof LmdbNativeException.PageNotFoundException
                || e instanceof LmdbNativeException.PanicException;
    }

    // a database LMDB cannot read, as a damaged disk leaves it: the start fails, naming the store, its directory and
    // the key of where it is (never the path), and what to do; the store is not made anew by itself, since it may
    // hold a block in force
    static IllegalStateException unreadable(LmdbNativeException e) {
        String failure = e.getClass().getName().substring(e.getClass().getPackageName().length() + 1)
                .replace('$', '.');
        return new IllegalStateException("The store of host state local cannot be opened: " + DIRECTORY + " under"
                + " data.collector.integrityCheck.database.location is not a database it can read (" + failure + ")."
                + " Remove that directory to start without what the host limiter learned and without the blocks in"
                + " force", e);
    }

    /**
     * Opens the store of a configuration, or joins the one open on its directory in this process. A store that cannot
     * be opened fails: the server does not start without it. A server that joins a store open on its directory gets
     * it with the settings of the server that opened it ({@code data.collector.limits.hosts-kept} and
     * {@code data.collector.integrityCheck.dbSizeInMb}); its own are checked, not used.
     *
     * @param configuration the configuration
     * @return the store, which the caller closes
     * @throws IllegalArgumentException when {@code data.collector.limits.hosts-kept} is not a whole number of 1 or more
     * @throws RuntimeException         when the environment cannot be opened
     */
    public static LmdbHostStateStore open(DynamicConfiguration configuration) {
        Path location = SequenceDbHelper.getSequenceDatabaseLocation(configuration);
        int kept = hostsKept(configuration);
        Path directory = location.resolve(DIRECTORY).toAbsolutePath().normalize();
        synchronized (OPEN) {
            LmdbHostStateStore store = OPEN.computeIfAbsent(directory,
                    opened -> new LmdbHostStateStore(configuration, location, opened, kept));
            store.users++;
            return store;
        }
    }

    static int hostsKept(DynamicConfiguration configuration) {
        String value = configuration.find(HOSTS_KEPT_KEY).map(String::strip).orElse("");
        if (value.isEmpty()) {
            return HOSTS_KEPT;
        }
        try {
            int kept = Integer.parseInt(value);
            if (kept >= 1) {
                return kept;
            }
        } catch (NumberFormatException _) {
            // said below
        }
        throw new IllegalArgumentException(HOSTS_KEPT_KEY + " is not a whole number of 1 or more");
    }

    /**
     * The store's directory.
     *
     * @return the directory
     */
    public Path directory() {
        return directory;
    }

    @Override
    public String name() {
        return "local";
    }

    @Override
    public Optional<StoredHost> load(String host) {
        byte[] form = onThread(() -> {
            try (Txn<ByteBuffer> txn = environment.env().txnRead()) {
                ByteBuffer value = db.get(txn, key(host));
                return value == null ? null : bytes(value);
            }
        });
        return form == null ? Optional.empty() : HostStateForm.read(host, form);
    }

    @Override
    public void save(String host, StoredHost state) {
        putForm(host, HostStateForm.write(state));
    }

    /**
     * Keeps a form as it is given, as a later dc might have written it; the bound holds. One write transaction.
     *
     * @param host the host
     * @param form the form
     */
    void putForm(String host, byte[] form) {
        ByteBuffer key = key(host);
        ByteBuffer value = direct(form);
        onThread(() -> {
            try (Txn<ByteBuffer> txn = environment.env().txnWrite()) {
                db.put(txn, key, value);
                if (db.stat(txn).entries > hostsKept) {
                    dropOldest(txn, host);
                }
                txn.commit();
            }
            return null;
        });
    }

    // drops the hosts written longest ago, one whose form this dc does not read first, never the one just kept nor one
    // with a live lease (instances share its budget now), until the bound holds or none is left to drop
    private void dropOldest(Txn<ByteBuffer> txn, String kept) {
        List<Map.Entry<String, Instant>> written = new ArrayList<>();
        Instant now = Instant.now();
        try (CursorIterable<ByteBuffer> entries = db.iterate(txn)) {
            for (CursorIterable.KeyVal<ByteBuffer> entry : entries) {
                String host = text(entry.key());
                ByteBuffer leased = leases.get(txn, key(host));
                boolean live = leased != null && HostStateForm.readLeases(host, bytes(leased)).stream()
                        .anyMatch(one -> one.liveAt(now));
                if (!host.equals(kept) && !live) {
                    written.add(Map.entry(host, HostStateForm.written(bytes(entry.val())).orElse(Instant.MIN)));
                }
            }
        }
        written.sort(Map.Entry.<String, Instant>comparingByValue().thenComparing(Map.Entry.comparingByKey()));
        long over = db.stat(txn).entries - hostsKept;
        for (int i = 0; i < over && i < written.size(); i++) {
            ByteBuffer dropped = key(written.get(i).getKey());
            db.delete(txn, dropped);
            leases.delete(txn, dropped);
        }
    }

    @Override
    public boolean delete(String host) {
        ByteBuffer key = key(host);
        return onThread(() -> {
            try (Txn<ByteBuffer> txn = environment.env().txnWrite()) {
                boolean leased = leases.delete(txn, key);
                boolean deleted = db.delete(txn, key) || leased;
                txn.commit();
                return deleted;
            }
        });
    }

    @Override
    public List<String> hosts() {
        return onThread(() -> {
            List<String> hosts = new ArrayList<>();
            try (Txn<ByteBuffer> txn = environment.env().txnRead();
                 CursorIterable<ByteBuffer> entries = db.iterate(txn)) {
                for (CursorIterable.KeyVal<ByteBuffer> entry : entries) {
                    hosts.add(text(entry.key()));
                }
            }
            hosts.sort(null);
            return hosts;
        });
    }

    @Override
    public int count() {
        return onThread(() -> {
            try (Txn<ByteBuffer> txn = environment.env().txnRead()) {
                return (int) Math.min(Integer.MAX_VALUE, db.stat(txn).entries);
            }
        });
    }

    @Override
    public int deleteStale(Instant writtenBefore, Instant now) {
        return onThread(() -> {
            try (Txn<ByteBuffer> txn = environment.env().txnWrite()) {
                List<String> stale = new ArrayList<>();
                try (CursorIterable<ByteBuffer> entries = db.iterate(txn)) {
                    for (CursorIterable.KeyVal<ByteBuffer> entry : entries) {
                        if (HostStateForm.stale(bytes(entry.val()), writtenBefore, now)) {
                            stale.add(text(entry.key()));
                        }
                    }
                }
                for (String host : stale) {
                    ByteBuffer key = key(host);
                    db.delete(txn, key);
                    leases.delete(txn, key);
                }
                txn.commit();
                return stale.size();
            }
        });
    }

    @Override
    public Budget update(String host, UnaryOperator<Budget> change) {
        ByteBuffer key = key(host);
        return onThread(() -> {
            try (Txn<ByteBuffer> txn = environment.env().txnWrite()) {
                Budget changed = change.apply(budget(txn, host, key));
                if (changed.state() != null) {
                    db.put(txn, key, direct(HostStateForm.write(changed.state())));
                    if (db.stat(txn).entries > hostsKept) {
                        dropOldest(txn, host);
                    }
                }
                if (changed.leases().isEmpty()) {
                    leases.delete(txn, key);
                } else {
                    leases.put(txn, key, direct(HostStateForm.writeLeases(changed.leases())));
                }
                Budget kept = budget(txn, host, key);
                txn.commit();
                return kept;
            }
        });
    }

    @Override
    public Budget read(String host) {
        ByteBuffer key = key(host);
        return onThread(() -> {
            try (Txn<ByteBuffer> txn = environment.env().txnRead()) {
                return budget(txn, host, key);
            }
        });
    }

    // what the store keeps under a key, in a transaction
    private Budget budget(Txn<ByteBuffer> txn, String host, ByteBuffer key) {
        ByteBuffer form = db.get(txn, key);
        StoredHost state = form == null ? null : HostStateForm.read(host, bytes(form)).orElse(null);
        ByteBuffer leased = leases.get(txn, key);
        List<Lease> kept = leased == null ? List.of() : HostStateForm.readLeases(host, bytes(leased));
        return new Budget(state, kept);
    }

    /**
     * Closes the store when the last server that opened it closes it: what it wrote is on disk.
     */
    @Override
    public void close() {
        synchronized (OPEN) {
            if (users == 0 || --users > 0) {
                return;
            }
            OPEN.remove(directory);
        }
        try {
            onThread(() -> {
                environment.close();
                return null;
            });
        } finally {
            thread.shutdown();
        }
    }

    // runs a read or a write on the store's thread, and waits for it to the end
    private <T> T onThread(Callable<T> work) {
        Future<T> done = thread.submit(work);
        boolean interrupted = false;
        try {
            while (true) {
                try {
                    return done.get();
                } catch (InterruptedException _) {
                    interrupted = true;
                } catch (ExecutionException e) {
                    if (e.getCause() instanceof RuntimeException failure) {
                        throw failure;
                    }
                    throw new IllegalStateException("The store of host state failed", e.getCause());
                }
            }
        } finally {
            if (interrupted) {
                Thread.currentThread().interrupt();
            }
        }
    }

    private ByteBuffer key(String host) {
        byte[] bytes = host.getBytes(StandardCharsets.UTF_8);
        if (bytes.length == 0 || bytes.length > environment.maxKeySize()) {
            throw new IllegalArgumentException("A host name of " + bytes.length + " bytes is not kept");
        }
        return direct(bytes);
    }

    private static ByteBuffer direct(byte[] bytes) {
        return ByteBuffer.allocateDirect(bytes.length).put(bytes).flip();
    }

    private static byte[] bytes(ByteBuffer buffer) {
        byte[] bytes = new byte[buffer.remaining()];
        buffer.duplicate().get(bytes);
        return bytes;
    }

    private static String text(ByteBuffer buffer) {
        return new String(bytes(buffer), StandardCharsets.UTF_8);
    }
}
