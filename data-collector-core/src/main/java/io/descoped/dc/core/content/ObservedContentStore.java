package io.descoped.dc.core.content;

import io.descoped.dc.api.content.ContentStore;
import io.descoped.dc.api.content.ContentStoreLimits;
import io.descoped.dc.api.content.ContentStream;
import io.descoped.dc.api.content.HealthContentStreamMonitor;
import io.descoped.dc.api.content.StoredMessage;
import io.descoped.dc.api.fetch.FetchInfo;
import io.descoped.dc.api.observer.ContentEvent;
import io.descoped.dc.api.observer.EngineObserver;
import io.descoped.dc.api.observer.Observation;
import io.descoped.dc.core.observer.EngineObservers;

import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.Function;

/**
 * A content store that reports its writes to the engine observers: pages added, entries and documents buffered, and
 * positions published.
 */
public final class ObservedContentStore implements ContentStore {

    private final ContentStore delegate;
    private final EngineObserver observer;

    ObservedContentStore(ContentStore delegate, EngineObserver observer) {
        this.delegate = delegate;
        this.observer = observer;
    }

    /**
     * Observes a content store with the engine observers.
     *
     * @param contentStore the content store
     * @return the observed content store, or the content store itself when it is observed already
     */
    public static ContentStore of(ContentStore contentStore) {
        return contentStore instanceof ObservedContentStore ? contentStore : new ObservedContentStore(contentStore, EngineObservers.instance());
    }

    @Override
    public void lock(String topic) {
        delegate.lock(topic);
    }

    @Override
    public void unlock(String topic) {
        delegate.unlock(topic);
    }

    @Override
    public ContentStream contentStream() {
        return delegate.contentStream();
    }

    @Override
    public String lastPosition(String topic) {
        return delegate.lastPosition(topic);
    }

    @Override
    public Set<String> contentKeys(String topic, String position) {
        return delegate.contentKeys(topic, position);
    }

    @Override
    public void addPaginationDocument(String topic, String position, String recordKey, byte[] recordContent,
                                      String contentKey, byte[] content, FetchInfo fetchInfo) {
        Observation observation = observer.addingPage(new ContentEvent(topic, length(recordContent) + length(content)));
        try {
            delegate.addPaginationDocument(topic, position, recordKey, recordContent, contentKey, content, fetchInfo);
        } catch (RuntimeException e) {
            observation.failed(e);
            throw e;
        } finally {
            observation.close();
        }
    }

    @Override
    public void bufferPaginationEntryDocument(String topic, String position, String contentKey, byte[] content, FetchInfo fetchInfo, Map<String, Object> state) {
        delegate.bufferPaginationEntryDocument(topic, position, contentKey, content, fetchInfo, state);
        observer.entryBuffered(new ContentEvent(topic, length(content)));
    }

    @Override
    public void bufferDocument(String topic, String position, String contentKey, byte[] content, FetchInfo fetchInfo) {
        delegate.bufferDocument(topic, position, contentKey, content, fetchInfo);
        observer.documentBuffered(new ContentEvent(topic, length(content)));
    }

    @Override
    public void read(String topic, String position, BiConsumer<String, Function<String, byte[]>> each)
            throws InterruptedException {
        delegate.read(topic, position, each);
    }

    @Override
    public boolean last(String topic, Consumer<StoredMessage> each) throws InterruptedException {
        return delegate.last(topic, each);
    }

    @Override
    public void read(String topic, UUID from, UUID to, Consumer<StoredMessage> each) throws InterruptedException {
        delegate.read(topic, from, to, each);
    }

    @Override
    public boolean read(String topic, UUID after, int limit, Consumer<StoredMessage> each)
            throws InterruptedException {
        return delegate.read(topic, after, limit, each);
    }

    @Override
    public boolean encrypted() {
        return delegate.encrypted();
    }

    @Override
    public void discard(String topic, String... position) {
        delegate.discard(topic, position);
    }

    @Override
    public void discard(String topic) {
        delegate.discard(topic);
    }

    @Override
    public void publish(String topic, String... position) {
        Observation observation = observer.publishing(new ContentEvent(topic, 0), position == null ? 0 : position.length);
        try {
            delegate.publish(topic, position);
        } catch (RuntimeException e) {
            observation.failed(e);
            throw e;
        } finally {
            observation.close();
        }
    }

    @Override
    public boolean isTopic(String topic) {
        return delegate.isTopic(topic);
    }

    @Override
    public String requireTopic(String topic) {
        return delegate.requireTopic(topic);
    }

    @Override
    public ContentStoreLimits limits() {
        return delegate.limits();
    }

    @Override
    public HealthContentStreamMonitor monitor() {
        return delegate.monitor();
    }

    @Override
    public void closeTopic(String topic) {
        delegate.closeTopic(topic);
    }

    @Override
    public boolean isClosed() {
        return delegate.isClosed();
    }

    @Override
    public void close() {
        delegate.close();
    }

    private static int length(byte[] content) {
        return content == null ? 0 : content.length;
    }
}
