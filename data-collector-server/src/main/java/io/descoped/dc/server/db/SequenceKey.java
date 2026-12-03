package io.descoped.dc.server.db;

import io.descoped.dc.api.ids.TimeOrderedIds;

import java.nio.ByteBuffer;
import java.util.Objects;
import java.util.UUID;

import static java.nio.charset.StandardCharsets.UTF_8;

/**
 * A key of a topic's index: a message id and its position.
 */
public class SequenceKey implements Comparable<SequenceKey> {

    private static final int LENGTH_BYTES = Short.BYTES;
    private static final int ID_BYTES = 2 * Long.BYTES;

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
     * @param keyBuffer the key's bytes
     * @return the key
     */
    public static SequenceKey fromByteBuffer(ByteBuffer keyBuffer) {
        Objects.requireNonNull(keyBuffer);
        int positionLength = Short.toUnsignedInt(keyBuffer.getShort());
        byte[] positionBytes = new byte[positionLength];
        keyBuffer.get(positionBytes);
        long idMostSignificantBits = keyBuffer.getLong();
        long idLeastSignificantBits = keyBuffer.getLong();
        String position = new String(positionBytes, UTF_8);
        UUID id = new UUID(idMostSignificantBits, idLeastSignificantBits);
        return new SequenceKey(id, position);
    }

    /**
     * Writes the key.
     *
     * @param allocatedBuffer the buffer to write to
     * @return the buffer, flipped
     */
    public ByteBuffer toByteBuffer(ByteBuffer allocatedBuffer) {
        Objects.requireNonNull(allocatedBuffer);
        byte[] key = position.getBytes(UTF_8);
        // the length is two bytes, unsigned; as one signed byte, a position over 127 bytes was read back as garbage (S5)
        if (LENGTH_BYTES + key.length + ID_BYTES > allocatedBuffer.remaining()) {
            throw new IllegalArgumentException("The integrity check index holds a position of at most "
                    + (allocatedBuffer.remaining() - LENGTH_BYTES - ID_BYTES) + " bytes in UTF-8: " + key.length);
        }
        allocatedBuffer.putShort((short) key.length);
        allocatedBuffer.put(key);
        allocatedBuffer.putLong(id.getMostSignificantBits());
        allocatedBuffer.putLong(id.getLeastSignificantBits());
        return allocatedBuffer.flip();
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
