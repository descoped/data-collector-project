package io.descoped.dc.core.value;

import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.charset.Charset;
import java.nio.charset.CharsetEncoder;
import java.nio.charset.CoderResult;
import java.nio.charset.CodingErrorAction;
import java.util.Arrays;
import java.util.function.Consumer;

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
        return bytes(charset, _ -> {
        });
    }

    // the text encoded into an array of dc's own, as large as the most the charset makes of it, then copied to one of
    // the exact length: Charset.encode starts from an estimate and leaves each buffer it outgrows on the heap as it is.
    // Each array worked in is wiped, then given to worked, which only a test reads (WipedTextTest)
    byte[] bytes(Charset charset, Consumer<byte[]> worked) {
        CharsetEncoder encoder = charset.newEncoder().onMalformedInput(CodingErrorAction.REPLACE)
                .onUnmappableCharacter(CodingErrorAction.REPLACE);
        byte[] work = new byte[(int) Math.min(Integer.MAX_VALUE - 8L,
                (long) Math.ceil(length * (double) encoder.maxBytesPerChar()) + 1)];
        while (true) {
            ByteBuffer out = ByteBuffer.wrap(work);
            CoderResult result = encoder.encode(CharBuffer.wrap(chars, 0, length), out, true);
            if (result.isUnderflow()) {
                result = encoder.flush(out);
            }
            if (result.isUnderflow()) {
                byte[] bytes = Arrays.copyOf(work, out.position());
                wipe(work, worked);
                return bytes;
            }
            // more than the charset said it makes at most: a larger array, and this one wiped
            int larger = Math.addExact(work.length, work.length);
            wipe(work, worked);
            work = new byte[larger];
            encoder.reset();
        }
    }

    private static void wipe(byte[] work, Consumer<byte[]> worked) {
        Arrays.fill(work, (byte) 0);
        worked.accept(work);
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
