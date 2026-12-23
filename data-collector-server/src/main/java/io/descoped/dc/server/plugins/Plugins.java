package io.descoped.dc.server.plugins;

import io.descoped.config.DynamicConfiguration;
import io.descoped.dc.api.internal.Plugin;
import io.descoped.dc.api.internal.PluginException;
import io.descoped.dc.api.internal.PluginLoader;
import io.descoped.dc.api.internal.Providers;
import io.descoped.dc.core.language.LanguageFeatures;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.stream.Stream;

/**
 * The plug-ins an operator installed: each folder of {@value #DIRECTORY} is one, its jar and the libraries it brings,
 * loaded into a module layer of its own by the API's {@link PluginLoader}, with core's rules of the language, whose parent is dc's, so two plug-ins can bring
 * two versions of a library, and a module dc has is taken from dc. Every provider of every plug-in is made and checked
 * before any is installed: dc starts with all of them or not at all.
 */
public final class Plugins {

    /**
     * The folder of the plug-ins; none are installed when it is not set or the folder is not there.
     */
    public static final String DIRECTORY = "data.collector.plugins.directory";

    private static final Logger LOG = LoggerFactory.getLogger(Plugins.class);

    private final List<Plugin> plugins;

    private Plugins(List<Plugin> plugins) {
        this.plugins = List.copyOf(plugins);
    }

    /**
     * Loads the plug-ins of the folder the configuration names, and installs nothing.
     *
     * @param configuration the configuration
     * @return the plug-ins, none when {@value #DIRECTORY} is not set, blank, or names a folder that is not there
     * @throws PluginException if the folder or a plug-in in it is not as it must be
     */
    public static Plugins load(DynamicConfiguration configuration) {
        String directory = configuration.find(DIRECTORY).map(String::strip).orElse("");
        if (directory.isEmpty()) {
            return new Plugins(List.of());
        }
        try {
            return load(Path.of(directory));
        } catch (InvalidPathException _) {
            throw new PluginException(DIRECTORY + " is not a path");
        }
    }

    static Plugins load(Path directory) {
        if (Files.notExists(directory)) {
            return new Plugins(List.of());
        }
        if (!Files.isDirectory(directory)) {
            throw new PluginException(DIRECTORY + " is not a folder");
        }
        List<Path> folders = new ArrayList<>();
        for (Path entry : entries(directory, DIRECTORY + " cannot be read")) {
            if (Files.isDirectory(entry)) {
                folders.add(entry);
            } else if (isJar(entry)) {
                throw new PluginException(DIRECTORY + " contains the jar " + entry.getFileName() + " outside a"
                        + " plug-in's folder: each plug-in has its own folder, with its jar and its libraries");
            }
        }
        if (folders.isEmpty()) {
            return new Plugins(List.of());
        }
        PluginLoader loader = PluginLoader.ofDc(LanguageFeatures::check);
        return new Plugins(folders.stream().map(folder -> {
            String name = folder.getFileName().toString();
            return loader.add(name, jars(name, folder));
        }).toList());
    }

    /**
     * Installs the plug-ins, before dc has looked any provider up.
     *
     * @throws PluginException       if the features of the language cannot be read with them
     * @throws IllegalStateException if dc has looked a provider up already
     */
    public void install() {
        if (plugins.isEmpty()) {
            return;
        }
        Providers.install(plugins.stream().map(Plugin::layer).toList());
        try {
            LanguageFeatures.installed();
        } catch (IllegalStateException e) {
            throw new PluginException("The plug-ins cannot be installed: " + e.getMessage());
        }
        plugins.forEach(plugin -> LOG.info("Plug-in {}: {}", plugin.name(), String.join(", ", plugin.gives())));
    }

    List<Plugin> plugins() {
        return plugins;
    }

    // the entries of a folder, without the hidden ones, in the order of their names
    private static List<Path> entries(Path folder, String failure) {
        try (Stream<Path> entries = Files.list(folder)) {
            return entries.filter(entry -> !entry.getFileName().toString().startsWith("."))
                    .sorted(Comparator.comparing(entry -> entry.getFileName().toString()))
                    .toList();
        } catch (IOException e) {
            throw new PluginException(failure + " (" + e.getClass().getName() + ")");
        }
    }

    private static boolean isJar(Path file) {
        return file.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".jar");
    }

    // a plug-in's jar and its libraries, directly in its folder
    private static List<Path> jars(String name, Path folder) {
        List<Path> jars = new ArrayList<>();
        for (Path entry : entries(folder, "Plug-in '" + name + "': the folder cannot be read")) {
            if (Files.isDirectory(entry)) {
                throw new PluginException("Plug-in '" + name + "': contains the folder " + entry.getFileName()
                        + ": a plug-in's jar and its libraries are directly in its folder");
            }
            if (isJar(entry)) {
                jars.add(entry);
            }
        }
        return jars;
    }
}
