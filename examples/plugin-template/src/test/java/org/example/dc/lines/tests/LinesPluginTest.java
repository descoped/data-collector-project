package org.example.dc.lines.tests;

import io.descoped.dc.testkit.plugin.PluginBoundary;
import io.descoped.dc.testkit.plugin.PluginCheck;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

/*
 * The plug-in loads as dc's server loads it from its folder: a named module that requires no module of dc but the
 * plug-in API, that says with provides what it gives, and whose language stands beside dc's. And it takes of dc the
 * plug-in API, and in its tests the test kit, alone: in its classes, its resources, the dependencies the build resolved
 * and its effective POM.
 */
class LinesPluginTest {

    @Test
    void itLoadsAsTheServerLoadsIt() {
        assertEquals(List.of("query language lines"), PluginCheck.assertLoads("org.example.dc.lines"));
    }

    @Test
    void itTakesOfDcThePlugInApiAndTheTestKitAlone() {
        PluginBoundary.assertHeld("org.example.dc.lines");
    }
}
