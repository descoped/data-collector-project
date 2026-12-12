package io.descoped.dc.fetcher.browser;

import io.descoped.dc.api.fetch.SecretInput;

import java.io.IOException;
import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.net.URI;
import java.nio.channels.FileChannel;
import java.nio.file.Path;
import java.util.function.Predicate;

/**
 * A secret of the tests in native memory, as dc gives a session one: its bytes and a workspace are given inside
 * {@link #withSegment}, on the thread that made it (a confined arena), and the workspace is wiped and freed after.
 * It counts how often it was read and asked where it may go.
 */
final class NativeSecret implements SecretInput, AutoCloseable {

    private final Arena arena;
    private final MemorySegment bytes;
    private final Predicate<URI> origins;
    private int reads;
    private int asked;

    private NativeSecret(Arena arena, MemorySegment bytes, Predicate<URI> origins) {
        this.arena = arena;
        this.bytes = bytes;
        this.origins = origins;
    }

    /**
     * A secret of bytes, copied into native memory.
     *
     * @param value   the bytes
     * @param origins where it may go
     * @return the secret, to close
     */
    static NativeSecret of(byte[] value, Predicate<URI> origins) {
        Arena arena = Arena.ofConfined();
        MemorySegment bytes = arena.allocate(value.length);
        MemorySegment.copy(MemorySegment.ofArray(value), 0, bytes, 0, value.length);
        return new NativeSecret(arena, bytes, origins);
    }

    /**
     * A secret read from a file straight into native memory, never through the heap.
     *
     * @param file    the file
     * @param origins where it may go
     * @return the secret, to close
     * @throws IOException when the file cannot be read
     */
    static NativeSecret read(Path file, Predicate<URI> origins) throws IOException {
        Arena arena = Arena.ofConfined();
        try (FileChannel channel = FileChannel.open(file)) {
            MemorySegment bytes = arena.allocate(channel.size());
            var buffer = bytes.asByteBuffer();
            while (buffer.hasRemaining() && channel.read(buffer) >= 0) {
                // read on
            }
            return new NativeSecret(arena, bytes, origins);
        } catch (IOException | RuntimeException e) {
            arena.close();
            throw e;
        }
    }

    @Override
    public long length() {
        return bytes.byteSize();
    }

    @Override
    public <R> R withSegment(long workspace, Use<R> action) throws IOException {
        reads++;
        try (Arena call = Arena.ofConfined()) {
            MemorySegment space = call.allocate(workspace);
            try {
                return action.apply(bytes.asReadOnly(), space);
            } finally {
                space.fill((byte) 0);
            }
        }
    }

    @Override
    public boolean mayGoTo(URI origin) {
        asked++;
        return origins.test(origin);
    }

    int reads() {
        return reads;
    }

    int asked() {
        return asked;
    }

    @Override
    public void close() {
        bytes.fill((byte) 0);
        arena.close();
    }
}
