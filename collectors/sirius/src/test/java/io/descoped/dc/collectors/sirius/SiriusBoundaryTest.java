package io.descoped.dc.collectors.sirius;

import io.descoped.dc.testkit.plugin.PluginBoundary;
import org.junit.jupiter.api.Test;

/**
 * The collector takes of dc the test kit alone.
 */
class SiriusBoundaryTest {

    @Test
    void itTakesOfDcTheTestKitAlone() {
        PluginBoundary.assertHeld("io.descoped.dc.collectors.sirius.tests");
    }
}
