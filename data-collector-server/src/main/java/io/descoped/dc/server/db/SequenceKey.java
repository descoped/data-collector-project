package io.descoped.dc.server.db;

import io.descoped.dc.api.ids.TimeOrderedIds;

import java.nio.ByteBuffer;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Objects;
import java.util.UUID;

import static java.nio.charset.StandardCharsets.UTF_8;

/**
 * A key of a topic's index: the message id and the position of a message. The index holds the key
 * ({@link #toByteBuffer}) and the position as its value ({@link #positionToByteBuffer}).
 */
public class SequenceKey implements Comparable<SequenceKey> {

    private static final int HASH_BYTES = 32;
    private static final int ID_BYTES = 2 * Long.BYTES;

    /**
     * The length of a key in bytes.
     */
    public static final int KEY_BYTES = HASH_BYTES + ID_BYTES;

    private final UUID id;
    private final String position;

    /**
     * Creates the key.
     *
     * @param id       the message id
     * @param position the position
     */
    public SequenceKey(UUID id, String position) {
        this.id = id;
        this.position = position;
    }

    /**
     * The message id.
     *
     * @return the id
     */
    public UUID id() {
        return id;
    }

    /**
     * The position.
     *
     * @return the position
     */
    public String position() {
        return position;
    }

    /**
     * Reads a key.
     *
     * @param keyBuffer   the key's bytes, as {@link #toByteBuffer} wrote them
     * @param valueBuffer the position's bytes, as {@link #positionToByteBuffer} wrote them
     * @return the key
     */
    public static SequenceKey fromByteBuffers(ByteBuffer keyBuffer, ByteBuffer valueBuffer) {
        Objects.requireNonNull(keyBuffer);
        Objects.requireNonNull(valueBuffer);
        int at = keyBuffer.position() + HASH_BYTES;
        UUID id = new UUID(keyBuffer.getLong(at), keyBuffer.getLong(at + Long.BYTES));
        byte[] positionBytes = new byte[valueBuffer.remaining()];
        valueBuffer.duplicate().get(positionBytes);
        return new SequenceKey(id, new String(positionBytes, UTF_8));
    }

    /**
     * Writes the key: a SHA-256 of the position and the message id, {@value #KEY_BYTES} bytes whatever the position's
     * length, so that LMDB's longest key never limits the positions a topic may hold, equal positions stand beside
     * one another in key order and, within a position, the messages stand in the order of their ids. The position
     * itself is the key's value ({@link #positionToByteBuffer}).
     *
     * @param allocatedBuffer the buffer to write to, of at least {@value #KEY_BYTES} bytes
     * @return the buffer, flipped
     */
    public ByteBuffer toByteBuffer(ByteBuffer allocatedBuffer) {
        Objects.requireNonNull(allocatedBuffer);
        allocatedBuffer.put(hash(position.getBytes(UTF_8)));
        allocatedBuffer.putLong(id.getMostSignificantBits());
        allocatedBuffer.putLong(id.getLeastSignificantBits());
        return allocatedBuffer.flip();
    }

    /**
     * Writes the position, the key's value.
     *
     * @return a new direct buffer of the position's UTF-8 bytes, flipped
     */
    public ByteBuffer positionToByteBuffer() {
        byte[] bytes = position.getBytes(UTF_8);
        return ByteBuffer.allocateDirect(bytes.length).put(bytes).flip();
    }

    private static byte[] hash(byte[] position) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(position);
        } catch (NoSuchAlgorithmException e) {
            // every JDK has SHA-256
            throw new IllegalStateException(e);
        }
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (o == null || getClass() != o.getClass()) return false;
        SequenceKey that = (SequenceKey) o;
        return Objects.equals(id, that.id) &&
                Objects.equals(position, that.position);
    }

    @Override
    public int hashCode() {
        return Objects.hash(id, position);
    }

    @Override
    public int compareTo(SequenceKey that) {
        return TimeOrderedIds.ORDER.compare(this.id, that.id);
    }

    @Override
    public String toString() {
        return "SequenceKey{" +
                "id=" + id +
                ", position='" + position + '\'' +
                '}';
    }
}
