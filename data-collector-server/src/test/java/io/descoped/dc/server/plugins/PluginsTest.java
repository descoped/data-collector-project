package io.descoped.dc.server.plugins;

import io.descoped.config.DynamicConfiguration;
import io.descoped.dc.api.function.FunctionProvider;
import io.descoped.dc.api.internal.Providers;
import io.descoped.dc.api.internal.Plugin;
import io.descoped.dc.api.internal.PluginException;
import io.descoped.dc.server.base.Configurations;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.ServiceLoader;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static io.descoped.dc.server.plugins.Sources.module;

/**
 * What the server loads from the folder of the plug-ins, and what stops the start: every refusal names the plug-in's
 * folder, and says nothing a plug-in threw and no value of the configuration. Nothing is installed here, so the other
 * tests of this JVM see dc as it is; {@link PluginServerTest} starts servers that install them.
 */
class PluginsTest {

    static final String SECRET = "s3cr3t-T0KEN-4711";

    private final Path directory = PluginJars.directory("plugins");

    private Path in(String plugin, String jar) {
        return directory.resolve(plugin).resolve(jar);
    }

    private static DynamicConfiguration configuration(Map<String, String> values) {
        return DynamicConfiguration.builder().source(Configurations.values(values)).build();
    }

    // the refusal of the folder as it is now, which holds each of the fragments
    private String refused(String... fragments) {
        PluginException refusal = assertThrows(PluginException.class, () -> Plugins.load(directory));
        String message = refusal.getMessage();
        for (String fragment : fragments) {
            assertTrue(message.contains(fragment), () -> "'" + fragment + "' in: " + message);
        }
        assertFalse(message.contains(directory.toString()), () -> "no path of the configuration in: " + message);
        assertFalse(message.contains(SECRET), () -> "nothing a plug-in threw in: " + message);
        assertNull(refusal.getCause());
        return message;
    }

    private static String call(Plugin plugin) {
        FunctionProvider provider = Providers.of(plugin.layer(), FunctionProvider.class).stream()
                .map(ServiceLoader.Provider::get)
                .findFirst()
                .orElseThrow();
        return (String) provider.functions().get("version").code().apply(List.of());
    }

    @Test
    void thatThereAreNoPlugInsWithoutAFolder() throws IOException {
        assertEquals(List.of(), Plugins.load(configuration(Map.of())).plugins());
        assertEquals(List.of(), Plugins.load(configuration(Map.of(Plugins.DIRECTORY, " "))).plugins());
        assertEquals(List.of(), Plugins.load(configuration(Map.of(Plugins.DIRECTORY,
                directory.resolve("none").toString()))).plugins());
        // an empty folder, with a file and hidden entries as a mounted volume may have
        Files.writeString(directory.resolve("README"), "no plug-in");
        Files.createDirectory(directory.resolve("..data"));
        assertEquals(List.of(), Plugins.load(configuration(Map.of(Plugins.DIRECTORY, directory.toString())))
                .plugins());
    }

    @Test
    void thatAProviderOfEveryKindIsFoundInItsPlugIn() {
        Sources.words(in("words", "words.jar"), "words", "words");
        Sources.functions(in("functions", "functions.jar"), "functions", "probed");
        Sources.everyOtherKind(in("probe", "probe.jar"));

        Plugins plugins = Plugins.load(configuration(Map.of(Plugins.DIRECTORY, directory.toString())));

        assertEquals(List.of("functions", "probe", "words"), plugins.plugins().stream().map(Plugin::name)
                .toList());
        assertEquals(List.of("function provider probed"), plugins.plugins().get(0).gives());
        assertEquals(List.of("signer provider mark", "fetcher canned", "content store probe",
                        "host state store probe", "processor probe", "engine observer probe.Observer"),
                plugins.plugins().get(1).gives());
        assertEquals(List.of("query language words"), plugins.plugins().get(2).gives());
        assertEquals("probed", call(plugins.plugins().get(0)));
        // each in a layer of its own, above dc's
        assertEquals(3, plugins.plugins().stream().map(Plugin::layer).distinct().count());
        plugins.plugins().forEach(plugin -> assertEquals(List.of(ModuleLayer.boot()), plugin.layer().parents()));
    }

    @Test
    void thatTwoPlugInsBringTwoVersionsOfALibrary() {
        for (String version : List.of("1", "2")) {
            Path library = Sources.library(in("v" + version, "shared-" + version + ".jar"), version);
            Sources.functions(in("v" + version, "plugin.jar"), "versioned" + version, "v" + version,
                    "shared.Library.version()", "", "requires shared;", library);
        }

        Plugins plugins = Plugins.load(directory);

        assertEquals(List.of("1", "2"), plugins.plugins().stream().map(PluginsTest::call).toList());
    }

    @Test
    void thatAModuleDcHasIsTakenFromDc() {
        // a plug-in that brings a copy of dc's slf4j, which is not read
        PluginJars.jar(in("logging", "slf4j-api.jar"), module("org.slf4j", "exports org.slf4j.copy;",
                Map.of("org/slf4j/copy/Copy.java", "package org.slf4j.copy; public final class Copy { }")));
        Sources.functions(in("logging", "plugin.jar"), "logging", "logging",
                "String.valueOf(org.slf4j.LoggerFactory.class.getModule().getLayer() == ModuleLayer.boot())", "",
                "requires org.slf4j;");

        Plugins plugins = Plugins.load(directory);

        assertEquals("true", call(plugins.plugins().get(0)));
        assertSame(ModuleLayer.boot(), plugins.plugins().get(0).layer().findModule("org.slf4j").orElseThrow()
                .getLayer());
    }

    @Test
    void thatAJarOutsideAFolderIsRefused() {
        Sources.functions(directory.resolve("loose.jar"), "loose", "loose");
        refused(Plugins.DIRECTORY + " contains the jar loose.jar outside a plug-in's folder");
    }

    @Test
    void thatASettingThatIsNoFolderIsRefused() throws IOException {
        Path file = Files.writeString(directory.resolve("file"), "");
        PluginException refusal = assertThrows(PluginException.class, () -> Plugins.load(file));
        assertEquals(Plugins.DIRECTORY + " is not a folder", refusal.getMessage());
    }

    @Test
    void thatAFolderWithoutAJarIsRefused() throws IOException {
        Files.createDirectory(directory.resolve("empty"));
        refused("Plug-in 'empty': contains no jar");
    }

    @Test
    void thatAFolderInAPlugInIsRefused() throws IOException {
        Sources.functions(in("nested", "plugin.jar"), "nested", "nested");
        Files.createDirectory(directory.resolve("nested").resolve("lib"));
        refused("Plug-in 'nested': contains the folder lib");
    }

    @Test
    void thatAFileThatIsNoJarIsRefused() throws IOException {
        Files.createDirectory(directory.resolve("broken"));
        Files.writeString(in("broken", "broken.jar"), "not a zip");
        refused("Plug-in 'broken': the jar broken.jar cannot be read as a module");
    }

    @Test
    void thatAModuleTwiceInAPlugInIsRefused() {
        Sources.library(in("twice", "shared-1.jar"), "1");
        Sources.library(in("twice", "shared-2.jar"), "2");
        refused("Plug-in 'twice': the jars shared-1.jar and shared-2.jar are both the module shared");
    }

    @Test
    void thatAModuleTheRuntimeLacksIsRefused() {
        // compiled against a module that is not beside it, as against a module of a JDK the runtime was not given
        Path absent = PluginJars.jar(PluginJars.directory("absent").resolve("absent.jar"),
                module("jdk.absent", "", Map.of()));
        Sources.functions(in("lacking", "plugin.jar"), "lacking", "lacking", "\"\"", "", "requires jdk.absent;",
                absent);
        refused("Plug-in 'lacking': does not resolve", "jdk.absent", "lacking");
    }

    @Test
    void thatASplitPackageIsRefused() {
        for (String name : List.of("left", "right")) {
            PluginJars.jar(in("split", name + ".jar"), module(name, "",
                    Map.of("split/Of" + name + ".java", "package split; class Of" + name + " { }")));
        }
        refused("Plug-in 'split': does not resolve", "split");
    }

    @Test
    void thatAPlugInThatRequiresMoreOfDcThanTheApiIsRefused() {
        Sources.functions(in("deep", "plugin.jar"), "deep", "deep", "\"\"", "", "requires io.descoped.dc.core;");
        refused("Plug-in 'deep': the module deep requires io.descoped.dc.core",
                "requires no dc module but io.descoped.dc.api");
    }

    @Test
    void thatAProviderInAJarWithoutAModuleInfoIsRefused() {
        PluginJars.jar(in("automatic", "automatic.jar"), Map.of(
                "automatic/Functions.java", Sources.functionSource("automatic", "automatic", "\"\"", ""),
                "META-INF/services/io.descoped.dc.api.function.FunctionProvider", "automatic.Functions\n"));
        refused("Plug-in 'automatic': the jar automatic.jar contains a provider of the plug-in API and has"
                + " no module-info");
    }

    @Test
    void thatAPlugInThatGivesNothingIsRefused() {
        Sources.library(in("nothing", "shared.jar"), "1");
        refused("Plug-in 'nothing': contains no provider of the plug-in API");
    }

    @Test
    void thatAProviderThatCannotBeMadeIsRefused() {
        Sources.functions(in("failing", "plugin.jar"), "failing", "failing", "\"\"",
                "throw new IllegalStateException(\"" + SECRET + "\");", "");
        refused("Plug-in 'failing': the function provider failing.Functions cannot be created",
                "java.lang.IllegalStateException");
    }

    @Test
    void thatAProviderWhoseLibraryIsNotThereIsRefused() {
        // compiled against a library that is not put beside it, which a plug-in without a requires would meet
        Path library = Sources.library(PluginJars.directory("left-out").resolve("shared.jar"), "1");
        Sources.functions(in("missing", "plugin.jar"), "missing", "missing", "\"\"", "shared.Library.version();",
                "requires static shared;", library);
        refused("Plug-in 'missing': the function provider missing.Functions cannot be created",
                "java.lang.NoClassDefFoundError");
    }

    @Test
    void thatTwoPlugInsWithOneFeatureAreRefused() {
        Sources.functions(in("first", "plugin.jar"), "first", "same");
        Sources.functions(in("second", "plugin.jar"), "second", "same");
        refused("Plug-in 'second': the function provider 'same' has the same name as the function provider of"
                + " plug-in 'first'");
    }

    @Test
    void thatTwoKindsOfFeatureWithOneNameAreRefused() {
        Sources.words(in("first", "plugin.jar"), "first", "same");
        Sources.functions(in("second", "plugin.jar"), "second", "same");
        refused("Plug-in 'second': the function provider 'same' has the same name as the query language of plug-in"
                + " 'first'");
    }

    @Test
    void thatAFeatureOfDcsNameIsRefused() {
        Sources.words(in("mine", "plugin.jar"), "mine", "jq");
        refused("Plug-in 'mine': the query language 'jq' has the same name as dc's own query language");
    }

    @Test
    void thatAStoreOfDcsNameIsRefused() {
        PluginJars.jar(in("store", "plugin.jar"), module("store", """
                requires io.descoped.dc.api;
                provides io.descoped.dc.api.limits.HostStateStoreProvider with store.Local;
                """, Map.of("store/Local.java", """
                package store;

                public final class Local implements io.descoped.dc.api.limits.HostStateStoreProvider {
                    public String name() { return "local"; }

                    public io.descoped.dc.api.limits.HostStateStore initialize(java.util.Map<String, String> c) {
                        return null;
                    }
                }
                """)));
        refused("Plug-in 'store': the host state store 'local' has the same name as dc's own host state store");
    }

    @Test
    void thatAContentStoreOfDcsNameIsRefused() {
        PluginJars.jar(in("content", "plugin.jar"), module("content", """
                requires io.descoped.dc.api;
                provides io.descoped.dc.api.content.ContentStoreProvider with content.Rawdata;
                """, Map.of("content/Rawdata.java", """
                package content;

                public final class Rawdata implements io.descoped.dc.api.content.ContentStoreProvider {
                    public String name() { return "rawdata"; }

                    public io.descoped.dc.api.content.ContentStore initialize(java.util.Map<String, String> c) {
                        return null;
                    }
                }
                """)));
        refused("Plug-in 'content': the content store 'rawdata' has the same name as dc's own content store");
    }

    @Test
    void thatANameTheLanguageTakesIsRefused() {
        Sources.words(in("taken", "plugin.jar"), "taken", "body");
        refused("Plug-in 'taken': A query language's name is a keyword of the language", "body");
    }

    @Test
    void thatAProcessorDcCannotMakeIsRefused() {
        PluginJars.jar(in("hidden", "plugin.jar"), module("hidden", """
                requires io.descoped.dc.api;
                provides io.descoped.dc.api.ProcessorProvider with hidden.Processors;
                """, Map.of("hidden/Processors.java", """
                package hidden;

                public final class Processors implements io.descoped.dc.api.ProcessorProvider {
                    public String name() { return "hidden"; }

                    public Class<? extends io.descoped.dc.api.Processor> processorClass() {
                        return Hidden.class;
                    }

                    public static final class Hidden implements io.descoped.dc.api.Processor {
                        public java.util.Map<String, Object> process(Input input) {
                            return java.util.Map.of();
                        }
                    }
                }
                """)));
        refused("Plug-in 'hidden': dc cannot create the processor hidden.Processors$Hidden");
    }
}
