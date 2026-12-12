package io.descoped.dc.fetcher.browser;

import io.descoped.dc.testkit.plugin.PluginBoundary;
import io.descoped.dc.testkit.plugin.PluginCheck;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * The plug-in loads as dc's server loads it from its folder, with the server's own checks, and takes of dc the
 * plug-in API, and in its tests the test kit, alone.
 */
class BrowserPluginTest {

    @Test
    void itLoadsAsTheServerLoadsIt() {
        assertEquals(List.of("fetcher browser"), PluginCheck.assertLoads("io.descoped.dc.fetcher.browser"));
    }

    @Test
    void itTakesOfDcThePlugInApiAndTheTestKitAlone() {
        PluginBoundary.assertHeld("io.descoped.dc.fetcher.browser");
    }
}
