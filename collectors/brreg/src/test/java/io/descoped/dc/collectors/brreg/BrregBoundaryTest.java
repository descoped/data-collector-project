package io.descoped.dc.collectors.brreg;

import io.descoped.dc.testkit.plugin.PluginBoundary;
import org.junit.jupiter.api.Test;

/**
 * The collector takes of dc the test kit alone, and in test scope the plug-in its live download writes to.
 */
class BrregBoundaryTest {

    @Test
    void itTakesOfDcTheTestKitAlone() {
        PluginBoundary.assertHeld("io.descoped.dc.collectors.brreg.tests");
    }
}
