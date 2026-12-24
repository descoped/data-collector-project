package io.descoped.dc.server.topics;

import io.descoped.config.DynamicConfiguration;
import io.descoped.dc.api.content.ContentStore;
import io.descoped.dc.api.content.ContentStoreProvider;
import io.descoped.dc.server.base.spi.Component;

import java.util.Objects;
import java.util.concurrent.locks.Lock;
import java.util.concurrent.locks.ReentrantLock;

/**
 * The content store the content of topics is browsed with, beside the store the workers publish to and on the same
 * configuration ({@link ContentStoreProvider#openBeside}, for the purpose {@code browse}): a read of it never closes
 * a running task's producer and never takes its topic's lock. It only reads, so a topic shows what the storage has
 * made readable. It is opened at the first use.
 */
@SuppressWarnings("try") // Component.close() is declared to throw Exception
public class BrowseContentStoreComponent implements Component {

    private final DynamicConfiguration configuration;
    private final Lock opening = new ReentrantLock();
    private ContentStore contentStore;
    private boolean closed;

    /**
     * Creates the component; the store is opened when it is first asked for.
     *
     * @param configuration the configuration
     */
    public BrowseContentStoreComponent(DynamicConfiguration configuration) {
        this.configuration = configuration;
    }

    @Override
    public void initialize() {
        // opened at the first use, so a server nobody browses has one store
    }

    @Override
    public boolean isOpen() {
        opening.lock();
        try {
            return contentStore != null && !closed;
        } finally {
            opening.unlock();
        }
    }

    /**
     * The store, opened by the first call.
     *
     * @return the store
     * @throws IllegalStateException once the component is closed
     */
    public ContentStore contentStore() {
        opening.lock();
        try {
            if (closed) {
                throw new IllegalStateException("The server is stopping");
            }
            if (contentStore == null) {
                contentStore = Objects.requireNonNull(ContentStoreProvider.openBeside(
                        configuration.find("data.collector.content.store").orElse(null), "browse",
                        configuration.asMap()), "contentStore");
            }
            return contentStore;
        } finally {
            opening.unlock();
        }
    }

    @Override
    @SuppressWarnings("unchecked") // the caller names the delegate's type
    public <R> R getDelegate() {
        return (R) contentStore();
    }

    @Override
    public void close() throws Exception {
        opening.lock();
        try {
            closed = true;
            if (contentStore != null) {
                contentStore.close();
                contentStore = null;
            }
        } finally {
            opening.unlock();
        }
    }
}
