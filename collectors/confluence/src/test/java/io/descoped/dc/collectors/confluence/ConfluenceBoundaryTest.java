package io.descoped.dc.collectors.confluence;

import io.descoped.dc.testkit.plugin.PluginBoundary;
import org.junit.jupiter.api.Test;

/**
 * The collector takes of dc the test kit and, in its tests, the reader of OpenAPI documents alone.
 */
class ConfluenceBoundaryTest {

    @Test
    void itTakesOfDcTheTestKitAlone() {
        PluginBoundary.assertHeld("io.descoped.dc.collectors.confluence.tests");
    }
}
