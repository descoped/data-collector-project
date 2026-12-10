package io.descoped.dc.testkit.heap;

import com.sun.management.HotSpotDiagnosticMXBean;

import java.io.IOException;
import java.lang.management.ManagementFactory;
import java.nio.file.Path;

/**
 * The child's side of {@link HeapCanary}: a subject ends with {@link #dump(Path)}, to the file it was given first.
 */
public final class HeapDump {

    /**
     * The line a subject prints when its heap is dumped.
     */
    static final String DUMPED = "DUMPED";

    private HeapDump() {
    }

    /**
     * Dumps the whole heap to a file, what is unreachable too (a stray copy is garbage, and a collection may not have
     * run), then prints {@value #DUMPED}.
     *
     * @param file the file, which must not exist
     * @throws IOException when the dump cannot be written
     */
    @SuppressWarnings("java:S106")
    public static void dump(Path file) throws IOException {
        ManagementFactory.getPlatformMXBean(HotSpotDiagnosticMXBean.class).dumpHeap(file.toString(), false);
        System.out.println(DUMPED);
    }
}
