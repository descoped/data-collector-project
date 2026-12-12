package io.descoped.dc.server.db;

import io.descoped.config.DynamicConfiguration;
import org.lmdbjava.Dbi;
import org.lmdbjava.Env;
import org.lmdbjava.Txn;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.File;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.Stream;

import static org.lmdbjava.DbiFlags.MDB_CREATE;

/**
 * An LMDB environment in a directory of its own: a topic's index, or the store of host state.
 */
public class LmdbEnvironment implements AutoCloseable {

    /**
     * The setting of the folder of the server's LMDB databases: the topics' indexes and the local store of host state.
     */
    public static final String DIRECTORY_KEY = "data.collector.lmdb.directory";
    /**
     * The setting of the most bytes each LMDB database may grow to.
     */
    public static final String MAX_BYTES_KEY = "data.collector.lmdb.max-bytes";

    private static final long MAX_BYTES = 50L << 20;
    // the least a database may grow to: LMDB's own failure at a smaller one would not name the key
    private static final long LEAST_BYTES = 1L << 20;
    private static final Logger LOG = LoggerFactory.getLogger(LmdbEnvironment.class);

    private final Path databaseDir;
    private final Env<ByteBuffer> env;
    private final String topic;
    private final AtomicBoolean closed = new AtomicBoolean(false);
    private final long mapSize;
    private Dbi<ByteBuffer> db;

    /**
     * Creates the environment's directory and opens the environment; the topic's database opens on first use.
     *
     * @param configuration the configuration
     * @param databaseDir   the parent directory
     * @param topic         the topic
     */
    public LmdbEnvironment(DynamicConfiguration configuration, Path databaseDir, String topic) {
        this(SequenceDbHelper.topicDirectory(databaseDir, topic), topic, configuration);
    }

    private LmdbEnvironment(Path directory, String database, DynamicConfiguration configuration) {
        this.databaseDir = directory;
        createDirectories(this.databaseDir);
        this.topic = database;
        mapSize = configuration == null ? MAX_BYTES : maxBytes(configuration.find(MAX_BYTES_KEY).orElse(null));
        env = createEnvironment();
    }

    /**
     * Creates a directory under the directory of the indexes and opens an environment in it, with one database: one
     * that is not a topic's index, in a directory no topic can have (its name is not a valid topic name), so an
     * integrity check of a topic never removes it.
     *
     * @param configuration the configuration
     * @param location      the directory of the indexes
     * @param directory     the directory's name, which starts with {@code _}
     * @param database      the database's name
     * @return the environment
     * @throws IllegalArgumentException when the directory's name is a topic's, or more than one segment
     */
    public static LmdbEnvironment named(DynamicConfiguration configuration, Path location, String directory,
                                        String database) {
        if (!directory.startsWith("_") || directory.contains("/") || directory.contains("\\")
                || directory.contains("..")) {
            throw new IllegalArgumentException("Not a directory of its own under the indexes: " + directory);
        }
        return new LmdbEnvironment(location.resolve(directory), database, configuration);
    }

    /**
     * Deletes a directory and everything in it.
     *
     * @param path the directory
     */
    public static void removePath(Path path) {
        try {
            if (path.toFile().exists()) {
                try (Stream<Path> paths = Files.walk(path)) {
                    paths.sorted(Comparator.reverseOrder()).map(Path::toFile).forEach(File::delete);
                }
            }
        } catch (IOException e) {
            throw new RuntimeException(e);
        }
    }

    /**
     * The environment.
     *
     * @return the environment
     */
    public Env<ByteBuffer> env() {
        return env;
    }

    /**
     * The largest key the environment takes.
     *
     * @return the size, in bytes
     */
    public int maxKeySize() {
        return env.getMaxKeySize();
    }

    /**
     * The environment's directory.
     *
     * @return the directory
     */
    public Path getDatabaseDir() {
        return databaseDir;
    }

    private void createDirectories(Path databaseDir) {
        if (!databaseDir.toFile().exists()) {
            try {
                Files.createDirectories(databaseDir);
            } catch (IOException e) {
                throw new RuntimeException(e);
            }
        }
    }

    // the most bytes of a database: a whole number of 1 MiB or more, 50 MiB when it is not set
    static long maxBytes(String value) {
        if (value == null || value.isBlank()) {
            return MAX_BYTES;
        }
        long bytes;
        try {
            bytes = Long.parseLong(value.strip());
        } catch (NumberFormatException _) {
            throw new IllegalArgumentException(MAX_BYTES_KEY + " is not a number of bytes");
        }
        if (bytes < LEAST_BYTES) {
            throw new IllegalArgumentException(MAX_BYTES_KEY + " is under " + LEAST_BYTES);
        }
        return bytes;
    }

    private Env<ByteBuffer> createEnvironment() {
        int numberOfDbs = 3;
        LOG.info("Create Lmdb database with numberOfDbs: {}, size: {}", numberOfDbs, mapSize);
        return Env.create()
                // LMDB also needs to know how large our DB might be. Over-estimating is OK.
                .setMapSize(mapSize)
                // LMDB also needs to know how many DBs (Dbi) we want to store in this Env.
                .setMaxDbs(numberOfDbs)
                // Now let's open the Env. The same path can be concurrently opened and
                // used in different processes, but do not open the same path twice in
                // the same process at the same time.
                .open(databaseDir.toFile());
    }

    /**
     * Opens the topic's database, creating it if needed.
     *
     * @return the database
     */
    public Dbi<ByteBuffer> open() {
        if (!closed.get() && db != null) {
            return db;
        }
        db = env.openDbi(topic, MDB_CREATE);
        return db;
    }

    void drop() {
        if (!closed.get() && db != null) {
            try (Txn<ByteBuffer> txn = env.txnWrite()) {
                db.drop(txn);
            }
        }
    }

    /**
     * Whether the environment is closed.
     *
     * @return true after it is closed
     */
    public boolean isClosed() {
        return closed.get();
    }

    @Override
    public void close() {
        // drop()
        if (closed.compareAndSet(false, true)) {
            env.close();
        }
    }
}
