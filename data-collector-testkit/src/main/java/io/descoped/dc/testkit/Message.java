package io.descoped.dc.testkit;

import io.descoped.dc.api.content.ContentStore;
import io.descoped.dc.api.content.ContentStreamBuffer;
import io.descoped.dc.api.content.ContentStreamConsumer;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

/**
 * A message of a topic: its position and its contents. Two messages are equal when their positions are and their
 * contents hold the same bytes under the same keys.
 *
 * @param position the position
 * @param contents each content key with its bytes, in the order of the message
 */
public record Message(String position, Map<String, byte[]> contents) {

    // where the rawdata store keeps the manifest of a message
    private static final String MANIFEST = "manifest.json";

    /**
     * Creates the message, with a copy of the map of its contents.
     *
     * @param position the position
     * @param contents the contents
     */
    public Message {
        Objects.requireNonNull(position, "position");
        contents = Collections.unmodifiableMap(new LinkedHashMap<>(contents));
    }

    /**
     * The messages of a topic of a store, from its start, in stream order.
     *
     * @param store the store
     * @param topic the topic
     * @param wait  how long to wait for one more message before the reading ends; zero once nothing writes to the topic
     * @return the messages
     * @throws InterruptedException when the reading thread is interrupted
     */
    public static List<Message> read(ContentStore store, String topic, Duration wait) throws InterruptedException {
        List<Message> messages = new ArrayList<>();
        try (ContentStreamConsumer consumer = store.contentStream().consumer(topic)) {
            ContentStreamBuffer buffer;
            while ((buffer = consumer.receive(Math.toIntExact(wait.toMillis()), TimeUnit.MILLISECONDS)) != null) {
                Map<String, byte[]> contents = new LinkedHashMap<>();
                for (String key : buffer.keys()) {
                    contents.put(key, buffer.get(key));
                }
                messages.add(new Message(buffer.position(), contents));
            }
        }
        return messages;
    }

    /**
     * The content of a key as UTF-8 text.
     *
     * @param key the key
     * @return the text, or {@code null} when the message has no such content
     */
    public String text(String key) {
        byte[] content = contents.get(key);
        return content == null ? null : new String(content, StandardCharsets.UTF_8);
    }

    // what the run stored of the entry: the message without its manifest, which holds the time of the request and the
    // like, different in every run
    Message stored() {
        Map<String, byte[]> stored = new LinkedHashMap<>(contents);
        stored.remove(MANIFEST);
        return new Message(position, stored);
    }

    @Override
    public boolean equals(Object other) {
        return other instanceof Message(var otherPosition, var otherContents) && position.equals(otherPosition)
                && contents.keySet().equals(otherContents.keySet())
                && contents.entrySet().stream()
                .allMatch(entry -> Arrays.equals(entry.getValue(), otherContents.get(entry.getKey())));
    }

    @Override
    public int hashCode() {
        int hash = position.hashCode();
        for (Map.Entry<String, byte[]> entry : contents.entrySet()) {
            hash += entry.getKey().hashCode() ^ Arrays.hashCode(entry.getValue());
        }
        return hash;
    }

    @Override
    public String toString() {
        return position + " " + contents.keySet().stream().map(key -> key + "=" + text(key))
                .collect(Collectors.joining(", ", "[", "]"));
    }
}
