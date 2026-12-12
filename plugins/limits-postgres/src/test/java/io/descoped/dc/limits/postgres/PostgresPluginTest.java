package io.descoped.dc.limits.postgres;

import io.descoped.dc.testkit.plugin.PluginBoundary;
import io.descoped.dc.testkit.plugin.PluginCheck;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * The plug-in loads as dc's server loads it from its folder, with the server's own checks, and takes of dc the
 * plug-in API, and in its tests the test kit, alone.
 */
class PostgresPluginTest {

    @Test
    void itLoadsAsTheServerLoadsIt() {
        assertEquals(List.of("store of host state postgres"), PluginCheck.assertLoads("io.descoped.dc.limits.postgres"));
    }

    @Test
    void itTakesOfDcThePlugInApiAndTheTestKitAlone() {
        PluginBoundary.assertHeld("io.descoped.dc.limits.postgres");
    }
}
