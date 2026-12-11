package io.descoped.dc.content.provider.rawdata;

import io.descoped.dc.testkit.plugin.PluginBoundary;
import io.descoped.dc.testkit.plugin.PluginCheck;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * The plug-in loads as dc's server loads it from its folder, with the server's own checks, and takes of dc the
 * plug-in API, and in its tests the test kit, alone.
 */
class RawdataPluginTest {

    @Test
    void itLoadsAsTheServerLoadsIt() {
        assertEquals(List.of("content store rawdata"), PluginCheck.assertLoads("io.descoped.dc.content.rawdata"));
    }

    @Test
    void itTakesOfDcThePlugInApiAndTheTestKitAlone() {
        PluginBoundary.assertHeld("io.descoped.dc.content.rawdata");
    }
}
