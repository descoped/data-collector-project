package io.descoped.dc.server.plugins;

import io.descoped.dc.api.internal.PluginLoader;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;

/*
 * The image's jlink links for plug-ins the modules of the JDK the API promises them (PluginLoader.JDK_MODULES, which
 * the test kit's PluginCheck holds a plug-in to), and java.base, which every runtime has: the Dockerfile's list and the
 * API's are one list.
 */
class RuntimeModulesTest {

    private static final Pattern PLUGINS = Pattern.compile("plugins=\"(?:\\$\\{plugins},)?([^\"]*)\"");

    @Test
    void thatTheImageLinksTheModulesOfTheJdkThePlugInsArePromised() throws IOException {
        Set<String> linked = new TreeSet<>(Set.of("java.base"));
        Matcher matcher = PLUGINS.matcher(Files.readString(Path.of("Dockerfile")));
        while (matcher.find()) {
            linked.addAll(Set.of(matcher.group(1).split(",")));
        }
        assertEquals(new TreeSet<>(PluginLoader.JDK_MODULES), linked);
    }
}
