package io.descoped.dc.content.provider.rawdata;

import io.descoped.dc.api.content.ContentStreamBuffer;
import io.descoped.dc.api.content.MetadataContent;
import io.descoped.rawdata.api.RawdataMessage;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * The content of one position: its id, its position and its data by content key.
 */
public class RawdataClientContentStreamBuffer implements ContentStreamBuffer {

    private final UUID id;
    private final String position;
    private final Map<String, byte[]> data;
    private final List<MetadataContent> manifestList;

    RawdataClientContentStreamBuffer(UUID id, String position, Map<String, byte[]> data, List<MetadataContent> manifestList) {
        this.id = id;
        this.position = position;
        this.data = data;
        this.manifestList = manifestList;
    }

    /**
     * The buffer of a rawdata message, which copies a content from the message only when it is asked for, so a reader
     * of one content of a large message holds no copy of the others.
     *
     * @param message the message, or {@code null}
     * @return the buffer, or {@code null} for no message
     */
    public static ContentStreamBuffer of(RawdataMessage message) {
        return message == null ? null : new Read(message);
    }

    // a message read from a topic: each get copies that content from the message, and data() copies them all
    private record Read(RawdataMessage message, List<MetadataContent> manifest) implements ContentStreamBuffer {

        Read(RawdataMessage message) {
            this(message, new ArrayList<>());
        }

        @Override
        public UUID id() {
            return message.id();
        }

        @Override
        public String position() {
            return message.position();
        }

        @Override
        public Set<String> keys() {
            return message.keys();
        }

        @Override
        public byte[] get(String contentKey) {
            return message.get(contentKey);
        }

        @Override
        public Map<String, byte[]> data() {
            return message.data();
        }
    }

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
     * Builds a buffer; the manifest entries are kept beside the data.
     */
    public static class Builder implements ContentStreamBuffer.Builder {

        private UUID id;
        private String position;
        final Map<String, byte[]> data = new LinkedHashMap<>();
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
        public Builder buffer(String contentKey, byte[] content, MetadataContent manifest) {
            data.put(contentKey, content);
            // do not add manifest entry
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
            return new RawdataClientContentStreamBuffer(id, position, data, manifestList);
        }

    }
}
