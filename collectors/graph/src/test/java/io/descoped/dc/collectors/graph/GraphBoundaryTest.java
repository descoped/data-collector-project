package io.descoped.dc.collectors.graph;

import io.descoped.dc.testkit.plugin.PluginBoundary;
import org.junit.jupiter.api.Test;

/**
 * The collector takes of dc the test kit and the simulator of Graph alone, and in test scope the reader its draft is
 * made with.
 */
class GraphBoundaryTest {

    @Test
    void itTakesOfDcTheTestKitAlone() {
        PluginBoundary.assertHeld("io.descoped.dc.collectors.graph.tests");
    }
}
