package io.descoped.dc.server.db;

import io.descoped.config.DynamicConfiguration;
import io.descoped.dc.api.ids.TimeOrderedIds;
import io.descoped.dc.core.util.CommonUtils;
import io.descoped.dc.server.recovery.PositionAndIdVersion;
import org.lmdbjava.CursorIterable;
import org.lmdbjava.Dbi;
import org.lmdbjava.Txn;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.SortedSet;
import java.util.TreeSet;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Predicate;
import java.util.function.Supplier;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * Reads the first and the last position of a topic's index.
 */
public class SequenceDbHelper {

    private static final Logger LOG = LoggerFactory.getLogger(SequenceDbHelper.class);

    private final LmdbEnvironment lmdbEnvironment;
    private final Dbi<ByteBuffer> dbi;

    /**
     * Creates the helper.
     *
     * @param lmdbEnvironment the index's environment
     * @param dbi             the index's database
     */
    public SequenceDbHelper(LmdbEnvironment lmdbEnvironment, Dbi<ByteBuffer> dbi) {
        this.lmdbEnvironment = lmdbEnvironment;
        this.dbi = dbi;
    }

    /**
     * The directory of the topics' indexes: {@code data.collector.lmdb.directory}, or {@code lmdb} in the working directory.
     *
     * @param configuration the configuration
     * @return the directory
     */
    public static Path getSequenceDatabaseLocation(DynamicConfiguration configuration) {
        String location = configuration.find(LmdbEnvironment.DIRECTORY_KEY).orElse(null);
        return ((Supplier<Path>) () -> {
            if (location == null || location.isEmpty()) {
                // dev directory
                return CommonUtils.currentPath().resolve("lmdb");
            } else if (location.startsWith("./")) {
                // relative path if starts with dot slash
                return CommonUtils.currentPath().resolve(location.substring(2)).resolve("lmdb");
            } else if (location.startsWith(".\\")) {
                // relative path if starts with dot slash
                return CommonUtils.currentPath().resolve(location.substring(2)).resolve("lmdb");
            } else if (location.startsWith(".//")) {
                // relative path if starts with dot slash
                return CommonUtils.currentPath().resolve(location.substring(3)).resolve("lmdb");
            } else if (location.startsWith(".")) {
                // relative path if starts with dot
                return CommonUtils.currentPath().resolve(location.substring(1)).resolve("lmdb");
            } else {
                // absolute path
                return Paths.get(location);
            }
        }).get();
    }

    /**
     * The directory of a topic's index under the directory of the indexes. The topic must be a name of a
     * directory ({@link #isDirectoryName}), so it is never spliced into the path as anything but one plain directory
     * name.
     *
     * @param location the directory of the indexes
     * @param topic    the topic
     * @return the topic's directory, inside {@code location}
     * @throws NullPointerException     if the topic is null
     * @throws IllegalArgumentException if the topic is not a name of a directory ({@link #isDirectoryName})
     */
    public static Path topicDirectory(Path location, String topic) {
        Objects.requireNonNull(topic, "topic");
        if (!isDirectoryName(topic)) {
            throw new IllegalArgumentException("Invalid topic name for a directory of the indexes: '"
                    + (topic.length() <= 100 ? topic : topic.substring(0, 100) + "...") + "'");
        }
        return location.resolve(topic);
    }

    // dc's own rule, whatever the content store's: a name that is one segment of a path, of letters, digits, '_', '.'
    // and '-', starting with a letter or digit, so a name from a request never reaches a path as '..' or with a '/'
    private static final Pattern DIRECTORY_NAME = Pattern.compile("[A-Za-z0-9][A-Za-z0-9_.-]{0,199}");

    /**
     * Whether a name can be the name of a topic's directory of the indexes, a dump or a copy: one segment of a path,
     * of letters, digits, {@code _}, {@code .} and {@code -}, starting with a letter or a digit, at most 200
     * characters. It is dc's rule for what reaches a path, whatever names the content store takes: a topic with
     * another name cannot be checked, dumped or recovered.
     *
     * @param name the name
     * @return {@code true} if it is; {@code false} for {@code null}
     */
    public static boolean isDirectoryName(String name) {
        return name != null && DIRECTORY_NAME.matcher(name).matches();
    }

    /**
     * The directories of the topics' indexes under the directory of the indexes: those whose name is a name of a
     * directory ({@link #isDirectoryName}). A directory of another kind there, such as the store of host state
     * ({@code _host-limits}), whose name no topic can have, is not one. A directory of the indexes that is not there yet
     * holds none: a server whose store of host state is elsewhere makes it with its first integrity check.
     *
     * @param location the directory of the indexes
     * @return the directories, in the order the file system lists them
     * @throws UncheckedIOException if the directory cannot be listed
     */
    public static List<Path> topicDirectories(Path location) {
        if (Files.notExists(location)) {
            return List.of();
        }
        try (Stream<Path> paths = Files.list(location)) {
            return paths.filter(path -> path.toFile().isDirectory())
                    .filter(path -> isDirectoryName(path.getFileName().toString()))
                    .toList();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /**
     * The position of the oldest message of the index.
     *
     * @return the position and its message id
     */
    public PositionAndIdVersion findFirstPosition() {
        // the keys stand in the order of a hash of the position, so the first key is no position in particular: the
        // first position is the one of the oldest message
        final PositionAndIdVersion positionAndIdVersion = new PositionAndIdVersion();
        try (Txn<ByteBuffer> txn = lmdbEnvironment.env().txnRead()) {
            for (CursorIterable.KeyVal<ByteBuffer> next : dbi.iterate(txn)) {
                SequenceKey sequenceKey = SequenceKey.fromByteBuffers(next.key(), next.val());
                positionAndIdVersion.compareAndSet(sequenceKey.id(), sequenceKey.position());
            }
        }
        return positionAndIdVersion;
    }

    /**
     * The index's last position.
     *
     * @return the position and its message id
     */
    public PositionAndIdVersion findLastPosition() {
        final PositionAndIdVersion positionAndIdVersion = new PositionAndIdVersion();
        // the groups come in the order of the keys' hash, not of the messages: every group is visited, and the oldest
        // message of all stays
        handlePositionDuplicates(event -> {
            positionAndIdVersion.compareAndSet(event.idSet().iterator().next(), event.sequenceKey().position());
            return true;
        });
        return positionAndIdVersion;
    }

    void handlePositionDuplicates(Predicate<DuplicateEvent> visit) {
        AtomicBoolean canceled = new AtomicBoolean(false);
        AtomicReference<SequenceKey> prevSequenceKey = new AtomicReference<>();
        Map<String, SortedSet<UUID>> duplicatePositionAndIdSet = new LinkedHashMap<>();
        try (Txn<ByteBuffer> txn = lmdbEnvironment.env().txnRead()) {
            Iterator<CursorIterable.KeyVal<ByteBuffer>> it = dbi.iterate(txn).iterator();
            while (!canceled.get() && it.hasNext()) {
                CursorIterable.KeyVal<ByteBuffer> next = it.next();
                SequenceKey sequenceKey = SequenceKey.fromByteBuffers(next.key(), next.val());

                // mark first position
                if (prevSequenceKey.get() == null) {
                    prevSequenceKey.set(sequenceKey);
                    continue;
                }

                // check if we got a duplicate
                if (prevSequenceKey.get().position().equals(sequenceKey.position())) {
                    // make counters for position and increment duplicateCount
                    duplicatePositionAndIdSet.computeIfAbsent(prevSequenceKey.get().position(), duplicateIdSet -> new TreeSet<>(TimeOrderedIds.ORDER)).add(prevSequenceKey.get().id());
                    duplicatePositionAndIdSet.get(sequenceKey.position()).add(sequenceKey.id());
                }

                // fire event on duplicates when prev is not equal to curr, or at the last key, which ends its group
                if (duplicatePositionAndIdSet.size() > 0
                        && (!prevSequenceKey.get().position().equals(sequenceKey.position()) || !it.hasNext())) {
                    SortedSet<UUID> idSet = duplicatePositionAndIdSet.get(prevSequenceKey.get().position());
                    try {
                        if (!visit.test(new DuplicateEvent(prevSequenceKey.get(), idSet, it.hasNext()))) {
                            canceled.set(true);
                        }
                    } catch (Exception e) {
                        LOG.error("Duplicate iteration error: {}", CommonUtils.captureStackTrace(e));
                        canceled.set(true);
                    }
                    duplicatePositionAndIdSet.clear();
                }

                // move marker to next
                prevSequenceKey.set(sequenceKey);
            }
        }
    }

    static class DuplicateEvent {
        private final SequenceKey sequenceKey;
        private final SortedSet<UUID> idSet;
        private final boolean hasNext;

        DuplicateEvent(SequenceKey sequenceKey, SortedSet<UUID> idSet, boolean hasNext) {
            this.sequenceKey = sequenceKey;
            this.idSet = idSet;
            this.hasNext = hasNext;
        }

        SequenceKey sequenceKey() {
            return sequenceKey;
        }

        SortedSet<UUID> idSet() {
            return idSet;
        }

        boolean hasNext() {
            return hasNext;
        }
    }

}
