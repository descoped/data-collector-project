package io.descoped.dc.collectors.tolltvinn;

import io.descoped.dc.testkit.plugin.PluginBoundary;
import org.junit.jupiter.api.Test;

/**
 * The collector takes of dc the test kit and the simulated Maskinporten alone.
 */
class TollTvinnBoundaryTest {

    @Test
    void itTakesOfDcTheTestKitAlone() {
        PluginBoundary.assertHeld("io.descoped.dc.collectors.tolltvinn.tests");
    }
}
