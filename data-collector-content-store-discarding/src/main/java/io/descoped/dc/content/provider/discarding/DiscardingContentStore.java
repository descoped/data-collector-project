package io.descoped.dc.content.provider.discarding;

import io.descoped.dc.api.content.BufferingContentStore;
import io.descoped.dc.api.content.ContentStoreLimits;
import io.descoped.dc.api.content.ContentStream;

/**
 * The content store {@code discarding}, the default of a {@code Worker} built without a content store setting: it
 * behaves as a store that keeps the content does ({@link BufferingContentStore}), and drops the content. It checks
 * topic names, positions, entry state and the limits of a publish, counts what it is given, and keeps the last
 * position written to each topic, in memory, for as long as the store lives.
 * <p>
 * What differs from a store that keeps the content, by design: there is no last message, a consumer receives
 * nothing, a position gets no id, nothing is encrypted, no configuration is required, and the last positions are
 * gone with the store.
 */
public class DiscardingContentStore extends BufferingContentStore {

    private final DiscardingContentStream contentStream;

    /**
     * Creates the store with the default limits ({@link ContentStoreLimits#DEFAULT}).
     */
    public DiscardingContentStore() {
        this(ContentStoreLimits.DEFAULT);
    }

    /**
     * Creates the store with the given limits.
     *
     * @param limits the limits a publish is checked against
     */
    public DiscardingContentStore(ContentStoreLimits limits) {
        super(limits);
        this.contentStream = new DiscardingContentStream(limits);
    }

    @Override
    public ContentStream contentStream() {
        return contentStream;
    }
}
