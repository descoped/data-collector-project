package io.descoped.dc.testkit.plugin;

import org.junit.jupiter.api.Test;

import java.lang.module.ModuleDescriptor;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

/*
 * Of the JDK, a plug-in requires only the modules the Java runtime of dc's image promises it: java.sql and
 * java.net.http pass, java.desktop and jdk.httpserver, which the runtime does not hold for plug-ins, do not; a module
 * of another library is no matter of this check.
 */
class PluginCheckTest {

    @Test
    void thatAModuleOfTheJdkTheRuntimeDoesNotPromiseIsFound() {
        ModuleDescriptor plugin = ModuleDescriptor.newModule("org.example.plugin")
                .requires("io.descoped.dc.api")
                .requires("java.sql")
                .requires("java.net.http")
                .requires("jdk.httpserver")
                .requires("java.desktop")
                .requires("com.example.library")
                .build();

        assertEquals(List.of("java.desktop", "jdk.httpserver"), PluginCheck.beyondTheRuntime(plugin));
    }
}
