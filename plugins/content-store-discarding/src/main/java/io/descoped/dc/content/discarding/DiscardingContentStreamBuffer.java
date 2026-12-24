package io.descoped.dc.content.discarding;

import io.descoped.dc.api.content.ContentStreamBuffer;
import io.descoped.dc.api.content.MetadataContent;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * A position on its way to a publish of the {@code discarding} store, which drops it there: its contents in the order
 * given, and its manifest.
 */
public class DiscardingContentStreamBuffer implements ContentStreamBuffer {

    private final UUID id;
    private final String position;
    private final Map<String, byte[]> data;
    private final List<MetadataContent> manifestList;

    DiscardingContentStreamBuffer(UUID id, String position, Map<String, byte[]> data, List<MetadataContent> manifestList) {
        this.id = id;
        this.position = position;
        this.data = data;
        this.manifestList = manifestList;
    }

    /**
     * {@inheritDoc}
     *
     * @return the id the builder was given, or {@code null}: the store gives a position no id
     */
    @Override
    public UUID id() {
        return id;
    }

    @Override
    public String position() {
        return position;
    }

    @Override
    public Set<String> keys() {
        return data.keySet();
    }

    @Override
    public byte[] get(String contentKey) {
        return data.get(contentKey);
    }

    @Override
    public Map<String, byte[]> data() {
        return data;
    }

    @Override
    public List<MetadataContent> manifest() {
        return manifestList;
    }

    /**
     * Builds a {@link DiscardingContentStreamBuffer}.
     */
    public static class Builder implements ContentStreamBuffer.Builder {

        private UUID id;
        private String position;
        private final Map<String, byte[]> data = new LinkedHashMap<>();
        private final List<MetadataContent> manifestList = new ArrayList<>();

        /**
         * Creates an empty builder.
         */
        public Builder() {
            // the state is in the fields
        }

        @Override
        public ContentStreamBuffer.Builder id(UUID id) {
            this.id = id;
            return this;
        }

        @Override
        public ContentStreamBuffer.Builder position(String position) {
            this.position = position;
            return this;
        }

        @Override
        public String position() {
            return position;
        }

        @Override
        public ContentStreamBuffer.Builder put(String key, byte[] payload) {
            data.put(key, payload);
            return this;
        }

        @Override
        public ContentStreamBuffer.Builder buffer(String contentKey, byte[] content, MetadataContent manifest) {
            data.put(contentKey, content);
            if (manifest != null) {
                manifestList.add(manifest);
            }
            return this;
        }

        @Override
        public byte[] get(String contentKey) {
            return data.get(contentKey);
        }

        @Override
        public Set<String> keys() {
            return data.keySet();
        }

        @Override
        public List<MetadataContent> manifest() {
            return manifestList;
        }

        @Override
        public ContentStreamBuffer build() {
            return new DiscardingContentStreamBuffer(id, position, data, manifestList);
        }
    }
}
