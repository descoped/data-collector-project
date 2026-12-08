package io.descoped.dc.core.value;

import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.charset.Charset;
import java.util.Arrays;

/**
 * A text that may hold a secret while it is put together, in an array of dc's own, which is wiped when the text
 * outgrows it and when it is closed. A {@code StringBuilder} leaves each array it outgrows, and its last one, on the
 * heap as they are. What is made of the text ({@link #text()}, {@link #bytes}) is a copy the caller owns.
 */
public final class WipedText implements AutoCloseable {

    private static final int FIRST = 64;

    private char[] chars;
    private int length;

    /**
     * An empty text.
     */
    public WipedText() {
        this(FIRST);
    }

    WipedText(int capacity) {
        chars = new char[Math.max(1, capacity)];
    }

    /**
     * Appends a character.
     *
     * @param c the character
     * @return this text
     */
    public WipedText append(char c) {
        room(1);
        chars[length++] = c;
        return this;
    }

    /**
     * Appends a text.
     *
     * @param text the text
     * @return this text
     */
    public WipedText append(CharSequence text) {
        int more = text.length();
        room(more);
        for (int i = 0; i < more; i++) {
            chars[length++] = text.charAt(i);
        }
        return this;
    }

    /**
     * Appends the characters of an array.
     *
     * @param text the characters, which are copied
     * @return this text
     */
    public WipedText append(char[] text) {
        room(text.length);
        System.arraycopy(text, 0, chars, length, text.length);
        length += text.length;
        return this;
    }

    /**
     * The characters as they are now, not copied: they read as zeros once this text is closed.
     *
     * @return the characters
     */
    public CharSequence view() {
        return CharBuffer.wrap(chars, 0, length).asReadOnlyBuffer();
    }

    /**
     * The text as a {@code String}, which cannot be wiped.
     *
     * @return the text
     */
    public String text() {
        return new String(chars, 0, length);
    }

    /**
     * The text encoded, without a {@code String} in between; the caller wipes the array when it is done with it.
     *
     * @param charset the charset; what it cannot hold is written as its replacement, as {@code String.getBytes} does
     * @return the bytes, in an array of their own
     */
    public byte[] bytes(Charset charset) {
        ByteBuffer encoded = charset.encode(CharBuffer.wrap(chars, 0, length));
        byte[] bytes = new byte[encoded.remaining()];
        encoded.get(bytes);
        Arrays.fill(encoded.array(), (byte) 0);
        return bytes;
    }

    /**
     * Wipes the text.
     */
    @Override
    public void close() {
        Arrays.fill(chars, '\0');
        length = 0;
    }

    // the array the text is in now
    char[] array() {
        return chars;
    }

    // room for more characters: a larger array, and the one outgrown wiped
    private void room(int more) {
        int needed = Math.addExact(length, more);
        if (needed <= chars.length) {
            return;
        }
        char[] larger = Arrays.copyOf(chars, Math.max(needed, chars.length * 2));
        Arrays.fill(chars, '\0');
        chars = larger;
    }

    /**
     * The class alone, never the text.
     *
     * @return the text
     */
    @Override
    public String toString() {
        return "WipedText";
    }
}
