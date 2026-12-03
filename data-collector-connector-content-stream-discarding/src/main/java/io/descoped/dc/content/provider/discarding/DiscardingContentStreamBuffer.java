package io.descoped.dc.content.provider.discarding;

import io.descoped.dc.api.content.ContentStreamBuffer;
import io.descoped.dc.api.content.MetadataContent;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * What the {@code discarding} store keeps of a position: the position, the content keys in the order given, the
 * length of each content and the manifest. The content itself is dropped, so {@link #get} gives {@code null} and
 * {@link #data} is empty.
 */
public class DiscardingContentStreamBuffer implements ContentStreamBuffer {

    private final UUID id;
    private final String position;
    private final Map<String, Integer> lengths;
    private final List<MetadataContent> manifestList;

    DiscardingContentStreamBuffer(UUID id, String position, Map<String, Integer> lengths, List<MetadataContent> manifestList) {
        this.id = id;
        this.position = position;
        this.lengths = lengths;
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
        return lengths.keySet();
    }

    /**
     * {@inheritDoc}
     *
     * @return {@code null}: the content is dropped
     */
    @Override
    public byte[] get(String contentKey) {
        return null;
    }

    /**
     * {@inheritDoc}
     *
     * @return an empty map: the content is dropped
     */
    @Override
    public Map<String, byte[]> data() {
        return Map.of();
    }

    @Override
    public List<MetadataContent> manifest() {
        return manifestList;
    }

    // the length of each content, by content key, in the order given
    Map<String, Integer> lengths() {
        return lengths;
    }

    /**
     * Builds a {@link DiscardingContentStreamBuffer}: it keeps the length of each content and drops the content.
     */
    public static class Builder implements ContentStreamBuffer.Builder {

        private UUID id;
        private String position;
        private final Map<String, Integer> lengths = new LinkedHashMap<>();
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
            lengths.put(key, payload.length);
            return this;
        }

        @Override
        public ContentStreamBuffer.Builder buffer(String contentKey, byte[] content, MetadataContent manifest) {
            lengths.put(contentKey, content.length);
            if (manifest != null) {
                manifestList.add(manifest);
            }
            return this;
        }

        /**
         * {@inheritDoc}
         *
         * @return {@code null}: the content is dropped
         */
        @Override
        public byte[] get(String contentKey) {
            return null;
        }

        @Override
        public Set<String> keys() {
            return lengths.keySet();
        }

        @Override
        public List<MetadataContent> manifest() {
            return manifestList;
        }

        @Override
        public ContentStreamBuffer build() {
            return new DiscardingContentStreamBuffer(id, position, lengths, manifestList);
        }
    }
}
