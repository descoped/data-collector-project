package io.descoped.dc.content.discarding;

import io.descoped.dc.api.content.ContentStore;
import io.descoped.dc.api.content.ContentStoreProvider;
import io.descoped.dc.api.content.ContentStoreLimits;

import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/**
 * Creates the {@code discarding} content store. It requires no configuration; it reads the limits of a publish
 * ({@link ContentStoreLimits#MAX_POSITION_BYTES}, {@link ContentStoreLimits#MAX_PUBLISH_BYTES}) when they are set.
 */
public class DiscardingContentStoreProvider implements ContentStoreProvider {

    /**
     * Creates the provider; the service loader calls it.
     */
    public DiscardingContentStoreProvider() {
        // no state
    }

    @Override
    public String name() {
        return "discarding";
    }

    @Override
    public Set<String> configurationKeys() {
        return new HashSet<>();
    }

    @Override
    public ContentStore initialize(Map<String, String> configuration) {
        return new DiscardingContentStore(ContentStoreLimits.of(configuration));
    }
}
