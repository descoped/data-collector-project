package io.descoped.dc.api.content;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.BooleanNode;
import com.fasterxml.jackson.databind.node.IntNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.fasterxml.jackson.databind.node.TextNode;
import com.fasterxml.jackson.databind.node.ValueNode;

import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.OptionalInt;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * The metadata of a piece of content, as a JSON object: metadata; for a fetch through {@code http} its HTTP info, with
 * its status and the request and response headers, and for a fetch through any other fetcher its fetch info, with the
 * fetcher, the final URL, the status when there is one and what the fetcher reports; and the state.
 */
public class MetadataContent {

    /**
     * The content key of the manifest of a position, which every content store writes beside the position's contents
     * ({@link #manifest(List)}).
     */
    public static final String CONTENT_KEY = "manifest.json";

    private static final ObjectMapper JSON = new ObjectMapper();

    private final ObjectNode elementNode;

    private MetadataContent(ObjectNode elementNode) {
        this.elementNode = elementNode;
    }

    /**
     * The JSON object as text.
     *
     * @return the JSON
     */
    public String toJSON() {
        return text(elementNode);
    }

    /**
     * The manifest of a position, as every content store writes it: a JSON array of the metadata of its contents, in
     * their order, as UTF-8.
     *
     * @param manifest the metadata of the contents
     * @return the bytes of the JSON
     */
    public static byte[] manifest(List<MetadataContent> manifest) {
        ArrayNode array = JSON.createArrayNode();
        manifest.forEach(metadata -> array.add(metadata.elementNode));
        return text(array).getBytes(StandardCharsets.UTF_8);
    }

    private static String text(Object value) {
        try {
            return JSON.writeValueAsString(value);
        } catch (JsonProcessingException e) {
            throw new UncheckedIOException(e);
        }
    }

    /**
     * The kind of content.
     */
    public enum ResourceType {
        /**
         * A page document.
         */
        PAGE,
        /**
         * A page entry.
         */
        ENTRY,
        /**
         * A document fetched for an entry.
         */
        DOCUMENT,
        /**
         * A record dc writes itself, of no request: a crawl's record of an entry, or of a commit of its frontier. Its
         * metadata has no URL, kind, size, SHA-256 or HTTP info.
         */
        RECORD
    }

    /**
     * A builder of {@link MetadataContent}.
     */
    public static class Builder {

        private final ObjectNode metadataNode = JSON.createObjectNode();
        private final ObjectNode requestHeaderNode = JSON.createObjectNode();
        private final ObjectNode responseHeaderNode = JSON.createObjectNode();
        private final ObjectNode httpInfoNode = JSON.createObjectNode();
        private final ObjectNode stateNode = JSON.createObjectNode();
        // the fetch info of a fetch through another fetcher than http, or null for http
        private ObjectNode fetchInfoNode;
        // a record dc writes itself has neither HTTP info nor fetch info
        private boolean ofRecord;

        /**
         * Creates an empty builder.
         */
        public Builder() {
            // the state is in the fields
        }

        /**
         * Sets the correlation ids, comma separated.
         *
         * @param correlationIds the correlation ids, or {@code null}
         * @return this builder
         */
        public Builder correlationId(List<UUID> correlationIds) {
            metadataNode.put("correlation-id", (correlationIds == null ? null : correlationIds.stream().map(UUID::toString).collect(Collectors.joining(","))));
            return this;
        }

        /**
         * Sets the topic.
         *
         * @param topic the topic
         * @return this builder
         */
        public Builder topic(String topic) {
            metadataNode.put("topic", topic);
            return this;
        }

        /**
         * Sets the position.
         *
         * @param position the position
         * @return this builder
         */
        public Builder position(String position) {
            metadataNode.put("position", position);
            return this;
        }

        /**
         * Sets the content key.
         *
         * @param contentKey the content key
         * @return this builder
         */
        public Builder contentKey(String contentKey) {
            metadataNode.put("content-key", contentKey);
            return this;
        }

        /**
         * Sets the kind of content.
         *
         * @param resourceType the kind
         * @return this builder
         */
        public Builder resourceType(ResourceType resourceType) {
            metadataNode.put("resource-type", resourceType.name().toLowerCase(Locale.ROOT));
            ofRecord = resourceType == ResourceType.RECORD;
            return this;
        }

        /**
         * Sets the content type.
         *
         * @param contentType the content type
         * @return this builder
         */
        public Builder contentType(String contentType) {
            metadataNode.put("content-type", contentType);
            return this;
        }

        /**
         * Sets the content length.
         *
         * @param contentLength the length, in bytes
         * @return this builder
         */
        public Builder contentLength(int contentLength) {
            metadataNode.put("content-length", contentLength);
            return this;
        }

        /**
         * Sets what is known of a response document stored as the source gave it: its kind, its size and its SHA-256,
         * and the answer's {@code Last-Modified}, {@code ETag} and {@code Content-Encoding}. An item, which is written
         * anew, has none of them.
         *
         * @param kind            the kind, or {@code null}
         * @param size            the size of the document, in bytes
         * @param sha256          the SHA-256 of the document, in hex
         * @param lastModified    the {@code Last-Modified}, or {@code null}
         * @param etag            the {@code ETag}, or {@code null}
         * @param contentEncoding the {@code Content-Encoding} the document came with, or {@code null}
         * @return this builder
         */
        public Builder document(String kind, long size, String sha256, String lastModified, String etag,
                                String contentEncoding) {
            putIfKnown("kind", kind);
            metadataNode.put("size", size);
            metadataNode.put("sha-256", sha256);
            putIfKnown("last-modified", lastModified);
            putIfKnown("etag", etag);
            putIfKnown("content-encoding", contentEncoding);
            return this;
        }

        private void putIfKnown(String name, String value) {
            if (value != null) {
                metadataNode.put(name, value);
            }
        }

        /**
         * Sets the request's duration.
         *
         * @param requestDurationNanoTime the duration, in nanoseconds
         * @return this builder
         */
        public Builder requestDurationNanoTime(long requestDurationNanoTime) {
            metadataNode.put("request-duration-nano-time", requestDurationNanoTime);
            return this;
        }

        /**
         * Sets the URL.
         *
         * @param url the URL
         * @return this builder
         */
        public Builder url(String url) {
            metadataNode.put("url", url);
            return this;
        }

        /**
         * Sets where a fetch ended after the redirects dc followed: the URL of the last, and how many there were.
         *
         * @param finalUrl  the URL the fetch ended at
         * @param redirects the redirects followed, more than 0
         * @return this builder
         */
        public Builder redirected(String finalUrl, int redirects) {
            metadataNode.put("final-url", finalUrl);
            metadataNode.put("redirects", redirects);
            return this;
        }

        /**
         * Sets the response status code.
         *
         * @param statusCode the status code
         * @return this builder
         */
        public Builder statusCode(int statusCode) {
            httpInfoNode.put("statusCode", statusCode);
            return this;
        }

        /**
         * Adds the request headers, each header's values comma separated.
         *
         * @param requestHeaders the headers, by name
         * @return this builder
         */
        public Builder requestHeaders(Map<String, List<String>> requestHeaders) {
            requestHeaders.forEach((key, value) -> requestHeaderNode.put(key, String.join(",", value)));
            return this;
        }

        /**
         * Adds the response headers, each header's values comma separated.
         *
         * @param responseHeaders the headers, by name
         * @return this builder
         */
        public Builder responseHeaders(Map<String, List<String>> responseHeaders) {
            responseHeaders.forEach((key, value) -> responseHeaderNode.put(key, String.join(",", value)));
            return this;
        }

        /**
         * Sets the fetch info of a fetch through another fetcher than {@code http}, which the metadata then has in
         * place of the HTTP info: the fetcher, the URL the fetch ended at, the status when there is one, and what the fetcher
         * reports, each as text.
         *
         * @param fetcher  the name of the fetcher
         * @param finalUrl the URL the fetch ended at, or {@code null}
         * @param status   the status, or empty
         * @param details  what the fetcher reports, by name
         * @return this builder
         */
        public Builder fetchInfo(String fetcher, String finalUrl, OptionalInt status, Map<String, String> details) {
            ObjectNode node = JSON.createObjectNode();
            node.put("fetcher", fetcher);
            node.put("final-url", finalUrl);
            if (status.isPresent()) {
                node.put("status", status.getAsInt());
            }
            if (!details.isEmpty()) {
                ObjectNode detailsNode = node.putObject("details");
                details.forEach(detailsNode::put);
            }
            fetchInfoNode = node;
            return this;
        }

        /**
         * Adds state values.
         *
         * @param stateMap the values, strings, integers or booleans; {@code null} adds nothing
         * @return this builder
         * @throws IllegalStateException if a value has another type
         */
        public Builder state(Map<String, Object> stateMap) {
            if (stateMap == null) {
                return this;
            }
            stateMap.entrySet().forEach(entry -> {
                ValueNode valueNode = switch (entry.getValue()) {
                    case String string -> new TextNode(string);
                    case Integer integer -> new IntNode(integer);
                    case Boolean bool -> BooleanNode.valueOf(bool);
                    case null, default -> throw new IllegalStateException("Unsupported state type!");
                };
                stateNode.set(entry.getKey(), valueNode);
            });
            return this;
        }

        /**
         * Builds the metadata: the HTTP info, or the fetch info when it is set, or neither for a
         * {@link ResourceType#RECORD record}; the state is left out when it is empty.
         *
         * @return the metadata
         */
        public MetadataContent build() {
            ObjectNode elementNode = JSON.createObjectNode();
            elementNode.set("metadata", metadataNode);
            if (fetchInfoNode != null) {
                elementNode.set("fetch-info", fetchInfoNode);
            } else if (!ofRecord) {
                httpInfoNode.set("request-headers", requestHeaderNode);
                httpInfoNode.set("response-headers", responseHeaderNode);
                elementNode.set("http-info", httpInfoNode);
            }
            if (!stateNode.isEmpty()) {
                elementNode.set("state", stateNode);
            }
            return new MetadataContent(elementNode);
        }
    }
}
