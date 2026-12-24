package io.descoped.dc.core.executor;

import io.descoped.dc.api.content.ContentStore;
import io.descoped.dc.api.content.ContentStoreLimits;
import io.descoped.dc.api.content.ContentStream;
import io.descoped.dc.api.content.HealthContentStreamMonitor;
import io.descoped.dc.api.content.StoredMessage;
import io.descoped.dc.api.fetch.FetchInfo;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.Function;

/**
 * The content store of a dry run: it keeps, by position, what the steps buffer, and stores nothing. A publish, a
 * discard and a page document are taken and dropped; the topic has no last position, as a topic no run has written
 * to. It has no content stream: nothing reads from it.
 */
final class DryRunStore implements ContentStore {

    /**
     * What an item buffered at its position.
     *
     * @param key      the content key
     * @param entry    whether it is the item itself ({@code entry}), or a document fetched under it
     * @param content  the content
     * @param info     the request of the response it is from
     * @param state    the item's state, empty for a document
     */
    record Buffered(String key, boolean entry, byte[] content, FetchInfo info, Map<String, Object> state) {

        // equal on the content's bytes, as on the other components
        @Override
        public boolean equals(Object other) {
            return other instanceof Buffered(var otherKey, boolean otherEntry, var otherContent, var otherInfo, var otherState)
                    && Objects.equals(key, otherKey) && entry == otherEntry && Arrays.equals(content, otherContent)
                    && Objects.equals(info, otherInfo) && Objects.equals(state, otherState);
        }

        @Override
        public int hashCode() {
            return 31 * Objects.hash(key, entry, info, state) + Arrays.hashCode(content);
        }

        // the content's size, not the content, and not the state, which may hold secret values
        @Override
        public String toString() {
            return "Buffered[key=" + key + ", entry=" + entry + ", content=" + content.length + " bytes]";
        }
    }

    private final Map<String, List<Buffered>> buffered = new LinkedHashMap<>();
    private final HealthContentStreamMonitor monitor = new HealthContentStreamMonitor(() -> false, () -> 0, () -> 0);

    /**
     * What the items buffered, by position, each position's in the order it was buffered.
     *
     * @return a copy
     */
    synchronized Map<String, List<Buffered>> buffered() {
        Map<String, List<Buffered>> copy = new LinkedHashMap<>();
        buffered.forEach((position, documents) -> copy.put(position, List.copyOf(documents)));
        return copy;
    }

    private synchronized void buffer(String position, Buffered document) {
        buffered.computeIfAbsent(position, _ -> new ArrayList<>()).add(document);
    }

    @Override
    public void lock(String topic) {
        // one dry run, nothing to share
    }

    @Override
    public void unlock(String topic) {
        // one dry run, nothing to share
    }

    @Override
    public ContentStream contentStream() {
        throw new UnsupportedOperationException("A dry run has no content stream");
    }

    @Override
    public String lastPosition(String topic) {
        return null;
    }

    @Override
    public synchronized Set<String> contentKeys(String topic, String position) {
        Set<String> keys = new LinkedHashSet<>();
        buffered.getOrDefault(position, List.of()).forEach(document -> keys.add(document.key()));
        return keys;
    }

    @Override
    public void addPaginationDocument(String topic, String position, String recordKey, byte[] recordContent,
                                      String contentKey, byte[] content, FetchInfo fetchInfo) {
        // a dry run keeps no page: the engine tells where it would
    }

    @Override
    public void bufferPaginationEntryDocument(String topic, String position, String contentKey, byte[] content,
                                              FetchInfo fetchInfo, Map<String, Object> state) {
        buffer(position, new Buffered(contentKey, true, content, fetchInfo,
                state == null ? Map.of() : new LinkedHashMap<>(state)));
    }

    @Override
    public void bufferDocument(String topic, String position, String contentKey, byte[] content,
                               FetchInfo fetchInfo) {
        buffer(position, new Buffered(contentKey, false, content, fetchInfo, Map.of()));
    }

    @Override
    public void read(String topic, String position, BiConsumer<String, Function<String, byte[]>> each) {
        throw new UnsupportedOperationException("A dry run has no content stream");
    }

    @Override
    public boolean last(String topic, Consumer<StoredMessage> each) {
        throw new UnsupportedOperationException("A dry run has no content stream");
    }

    @Override
    public void read(String topic, UUID from, UUID to, Consumer<StoredMessage> each) {
        throw new UnsupportedOperationException("A dry run has no content stream");
    }

    @Override
    public boolean read(String topic, UUID after, int limit, Consumer<StoredMessage> each) {
        throw new UnsupportedOperationException("A dry run has no content stream");
    }

    @Override
    public boolean encrypted() {
        return false;
    }

    @Override
    public void publish(String topic, String... position) {
        // nothing is stored
    }

    @Override
    public void discard(String topic, String... position) {
        // nothing is stored
    }

    @Override
    public void discard(String topic) {
        // nothing is stored
    }

    // nothing is stored, so no backend's rule applies: any name is a label
    @Override
    public boolean isTopic(String topic) {
        return topic != null && !topic.isBlank();
    }

    // nothing is stored, so nothing is too long
    @Override
    public ContentStoreLimits limits() {
        return new ContentStoreLimits(Integer.MAX_VALUE, Integer.MAX_VALUE);
    }

    @Override
    public HealthContentStreamMonitor monitor() {
        return monitor;
    }

    @Override
    public void closeTopic(String topic) {
        // no topic is open
    }

    @Override
    public boolean isClosed() {
        return false;
    }

    @Override
    public void close() {
        // nothing is open
    }
}
