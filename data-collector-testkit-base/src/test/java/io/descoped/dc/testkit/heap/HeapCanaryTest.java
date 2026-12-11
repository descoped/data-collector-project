package io.descoped.dc.testkit.heap;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * The heap canary finds what it should: a subject that reads the canary into a {@code String} leaves it on its heap,
 * one that reads it into native memory does not.
 */
@Timeout(300)
class HeapCanaryTest {

    @TempDir
    Path folder;

    @Test
    void thatACopyOnTheHeapIsFound() throws Exception {
        HeapCanary canary = HeapCanary.create(folder, "canary.secret");
        canary.run(OnTheHeap.class, canary.file().toString()).assertLeaked("ascii");
        HeapCanary.Run run = canary.run(OnTheHeap.class, canary.file().toString());
        assertThrows(AssertionError.class, run::assertClean);
    }

    @Test
    void thatNativeMemoryIsNotTheHeap() throws Exception {
        HeapCanary canary = HeapCanary.create(folder, "canary.secret");
        canary.run(OffTheHeap.class, canary.file().toString()).assertClean();
    }

    /**
     * Reads the canary into a {@code String}, and keeps it.
     */
    public static final class OnTheHeap {

        @SuppressWarnings("unused")
        private static String kept;

        private OnTheHeap() {
        }

        public static void main(String[] args) throws IOException {
            kept = Files.readString(Path.of(args[1]), StandardCharsets.US_ASCII);
            HeapDump.dump(Path.of(args[0]));
        }
    }

    /**
     * Reads the canary into native memory, and keeps it there until the heap is dumped.
     */
    public static final class OffTheHeap {

        private OffTheHeap() {
        }

        public static void main(String[] args) throws IOException {
            try (Arena arena = Arena.ofConfined(); FileChannel file = FileChannel.open(Path.of(args[1]))) {
                MemorySegment held = arena.allocate(file.size());
                file.read(held.asByteBuffer());
                HeapDump.dump(Path.of(args[0]));
            }
        }
    }
}
