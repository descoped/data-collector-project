package io.descoped.dc.collectors.altinn3;

import io.descoped.dc.testkit.plugin.PluginBoundary;
import org.junit.jupiter.api.Test;

/**
 * The collector takes of dc the test kit and the simulated Maskinporten alone.
 */
class Altinn3BoundaryTest {

    @Test
    void itTakesOfDcTheTestKitAlone() {
        PluginBoundary.assertHeld("io.descoped.dc.collectors.altinn.tests");
    }
}
