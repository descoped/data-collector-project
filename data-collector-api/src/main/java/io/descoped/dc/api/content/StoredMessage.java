package io.descoped.dc.api.content;

import io.descoped.dc.api.ids.TimeOrderedIds;

import java.util.UUID;

/**
 * A message of a topic as a content store reads it back ({@link ContentStore#last}, {@link ContentStore#read(String,
 * UUID, UUID, java.util.function.Consumer)}): its id, its position, and its content by key as the store was given it.
 * It is to be asked while the message is being read only.
 */
public interface StoredMessage {

    /**
     * The message id: a UUIDv7, which orders the messages of a topic by {@link TimeOrderedIds#ORDER}.
     *
     * @return the id
     */
    UUID id();

    /**
     * The message's position.
     *
     * @return the position
     */
    String position();

    /**
     * The content under a key, as the store was given it: a store that encrypts decrypts it. The manifest is under
     * {@link MetadataContent#CONTENT_KEY}.
     *
     * @param contentKey the key
     * @return the content, or {@code null} when the message has none under the key
     */
    byte[] content(String contentKey);
}
