package io.descoped.dc.server.plugins;

import io.descoped.config.DynamicConfiguration;
import io.descoped.dc.api.Processor;
import io.descoped.dc.api.ProcessorProvider;
import io.descoped.dc.api.connector.ConnectorProvider;
import io.descoped.dc.api.content.ContentStoreInitializer;
import io.descoped.dc.api.fetch.FetcherProvider;
import io.descoped.dc.api.function.FunctionProvider;
import io.descoped.dc.api.internal.Providers;
import io.descoped.dc.api.limits.HostStateStoreInitializer;
import io.descoped.dc.api.observer.EngineObserver;
import io.descoped.dc.api.query.QueryLanguage;
import io.descoped.dc.api.signing.SignerProvider;
import io.descoped.dc.core.language.LanguageFeatures;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.lang.module.Configuration;
import java.lang.module.FindException;
import java.lang.module.ModuleDescriptor;
import java.lang.module.ModuleFinder;
import java.lang.module.ModuleReference;
import java.lang.module.ResolutionException;
import java.lang.reflect.Modifier;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.ServiceConfigurationError;
import java.util.ServiceLoader;
import java.util.function.Function;
import java.util.stream.Stream;

/**
 * The plug-ins an operator installed: each folder of {@value #DIRECTORY} is one, its jar and the libraries it brings,
 * loaded into a module layer of its own, whose parent is dc's, so two plug-ins can bring two versions of a library,
 * and a module dc has is taken from dc. Every provider of every plug-in is made and checked before any is installed:
 * dc starts with all of them or not at all.
 */
public final class Plugins {

    /**
     * The folder of the plug-ins; none are installed when it is not set or the folder is not there.
     */
    public static final String DIRECTORY = "data.collector.plugins.dir";

    private static final Logger LOG = LoggerFactory.getLogger(Plugins.class);

    // the modules of dc are named under this, and a plug-in requires the API of them alone
    private static final String DC = "io.descoped.dc.";
    private static final String API = "io.descoped.dc.api";

    // the store of host state the server has itself, which is no provider
    private static final String LOCAL_STORE = "local";

    private final List<Plugin> plugins;

    private Plugins(List<Plugin> plugins) {
        this.plugins = List.copyOf(plugins);
    }

    /**
     * A plug-in that was loaded.
     *
     * @param name  the name of its folder
     * @param layer its module layer
     * @param gives what it gives dc, each as its kind and its name
     */
    record Plugin(String name, ModuleLayer layer, List<String> gives) {
    }

    // the kinds of provider; a name is unique within a namespace, and an engine observer has none
    private enum Namespace {
        FEATURE, CONTENT_STORE, HOST_STATE_STORE, PROCESSOR
    }

    private record Kind<S>(Class<S> service, String what, Namespace namespace, Function<S, String> name) {
    }

    private static final Kind<QueryLanguage> LANGUAGE =
            new Kind<>(QueryLanguage.class, "query language", Namespace.FEATURE, QueryLanguage::name);
    private static final Kind<FunctionProvider> FUNCTIONS =
            new Kind<>(FunctionProvider.class, "provider of functions", Namespace.FEATURE, FunctionProvider::name);
    private static final Kind<SignerProvider> SIGNERS =
            new Kind<>(SignerProvider.class, "provider of signers", Namespace.FEATURE, SignerProvider::name);
    private static final Kind<FetcherProvider> FETCHER =
            new Kind<>(FetcherProvider.class, "fetcher", Namespace.FEATURE, FetcherProvider::name);
    private static final Kind<ConnectorProvider> CONNECTOR =
            new Kind<>(ConnectorProvider.class, "connector", Namespace.FEATURE, ConnectorProvider::name);
    private static final Kind<ContentStoreInitializer> CONTENT_STORE = new Kind<>(ContentStoreInitializer.class,
            "content store", Namespace.CONTENT_STORE, ContentStoreInitializer::name);
    private static final Kind<HostStateStoreInitializer> HOST_STATE_STORE = new Kind<>(HostStateStoreInitializer.class,
            "store of host state", Namespace.HOST_STATE_STORE, HostStateStoreInitializer::name);
    private static final Kind<ProcessorProvider> PROCESSOR =
            new Kind<>(ProcessorProvider.class, "processor", Namespace.PROCESSOR, ProcessorProvider::name);
    private static final Kind<EngineObserver> OBSERVER =
            new Kind<>(EngineObserver.class, "engine observer", null, null);

    private static final List<Kind<?>> KINDS = List.of(LANGUAGE, FUNCTIONS, SIGNERS, FETCHER, CONNECTOR, CONTENT_STORE,
            HOST_STATE_STORE, PROCESSOR, OBSERVER);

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
                throw new PluginException(DIRECTORY + " holds the jar " + entry.getFileName() + " outside a plug-in's"
                        + " folder: each plug-in is a folder of its own, with its jar and its libraries");
            }
        }
        if (folders.isEmpty()) {
            return new Plugins(List.of());
        }
        Installation installation = Installation.ofDc();
        return new Plugins(folders.stream().map(installation::add).toList());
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

    private static PluginException refused(String plugin, String why) {
        return new PluginException("Plug-in '" + plugin + "': " + why);
    }

    // the class of what a plug-in threw; its message is never shown
    private static String thrown(Throwable e) {
        Throwable cause = e instanceof ServiceConfigurationError && e.getCause() != null ? e.getCause() : e;
        return cause.getClass().getName();
    }

    // dc with the plug-ins loaded so far: the names that are taken, and the providers of the language's features
    private static final class Installation {

        private final ModuleLayer dc;
        private final Map<Namespace, Map<String, String>> taken = new EnumMap<>(Namespace.class);
        private final List<QueryLanguage> languages = new ArrayList<>();
        private final List<FunctionProvider> functions = new ArrayList<>();
        private final List<SignerProvider> signers = new ArrayList<>();
        private final List<FetcherProvider> fetchers = new ArrayList<>();
        private final List<ConnectorProvider> connectors = new ArrayList<>();

        private Installation(ModuleLayer dc) {
            this.dc = dc;
            for (Namespace namespace : Namespace.values()) {
                taken.put(namespace, new HashMap<>());
            }
            taken.get(Namespace.HOST_STATE_STORE).put(LOCAL_STORE, "dc's own store of host state");
        }

        static Installation ofDc() {
            ModuleLayer layer = ProcessorProvider.class.getModule().getLayer();
            if (layer == null) {
                throw new PluginException("Plug-ins need dc on the module path");
            }
            Installation installation = new Installation(layer);
            KINDS.forEach(installation::own);
            return installation;
        }

        private <S> void own(Kind<S> kind) {
            if (kind.namespace() == null) {
                return;
            }
            for (ServiceLoader.Provider<S> provider : Providers.own(kind.service())) {
                S made = provider.get();
                keep(made);
                taken.get(kind.namespace()).put(kind.name().apply(made), "dc's own " + kind.what());
            }
        }

        // the providers of the language's features are checked together, by core's rules
        private void keep(Object provider) {
            if (provider instanceof QueryLanguage language) {
                languages.add(language);
            }
            if (provider instanceof FunctionProvider function) {
                functions.add(function);
            }
            if (provider instanceof SignerProvider signer) {
                signers.add(signer);
            }
            if (provider instanceof FetcherProvider fetcher) {
                fetchers.add(fetcher);
            }
            if (provider instanceof ConnectorProvider connector) {
                connectors.add(connector);
            }
        }

        Plugin add(Path folder) {
            String name = folder.getFileName().toString();
            ModuleLayer layer = layer(name, jars(name, folder));
            List<String> gives = new ArrayList<>();
            KINDS.forEach(kind -> add(name, layer, kind, gives));
            if (gives.isEmpty()) {
                throw refused(name, "gives dc no provider: its module says what it provides with `provides` in its"
                        + " module-info, and a module dc has already is taken from dc");
            }
            try {
                LanguageFeatures.check(languages, functions, signers, fetchers, connectors);
            } catch (IllegalStateException e) {
                // core's own words, in names of providers and classes; never the cause
                throw refused(name, e.getMessage());
            } catch (RuntimeException | LinkageError e) {
                throw refused(name, "a provider of a feature of the language failed with " + thrown(e));
            }
            return new Plugin(name, layer, List.copyOf(gives));
        }

        private static List<Path> jars(String name, Path folder) {
            List<Path> jars = new ArrayList<>();
            for (Path entry : entries(folder, "Plug-in '" + name + "': the folder cannot be read")) {
                if (Files.isDirectory(entry)) {
                    throw refused(name, "holds the folder " + entry.getFileName() + ": a plug-in's jar and its"
                            + " libraries are directly in its folder");
                }
                if (isJar(entry)) {
                    jars.add(entry);
                }
            }
            if (jars.isEmpty()) {
                throw refused(name, "holds no jar");
            }
            return jars;
        }

        private ModuleLayer layer(String name, List<Path> jars) {
            Configuration parent = dc.configuration();
            Map<String, Path> modules = new HashMap<>();
            List<String> roots = new ArrayList<>();
            for (Path jar : jars) {
                ModuleDescriptor module = describe(name, jar);
                Path other = modules.putIfAbsent(module.name(), jar);
                if (other != null) {
                    throw refused(name, "the jars " + other.getFileName() + " and " + jar.getFileName()
                            + " are both the module " + module.name());
                }
                // a module dc has is dc's: the plug-in's copy is not read
                if (parent.findModule(module.name()).isEmpty()) {
                    check(name, jar, module);
                    roots.add(module.name());
                }
            }
            try {
                Configuration resolved = parent.resolve(ModuleFinder.of(),
                        ModuleFinder.of(jars.toArray(Path[]::new)), roots);
                // the platform's loader as the parent: a plug-in sees the modules it reads, never dc's class path
                return dc.defineModulesWithOneLoader(resolved, ClassLoader.getPlatformClassLoader());
            } catch (FindException | ResolutionException | LayerInstantiationException e) {
                // the module system's words: names of modules and packages
                throw refused(name, "does not resolve: " + e.getMessage());
            } catch (IllegalArgumentException | SecurityException e) {
                throw refused(name, "cannot be loaded: " + e.getClass().getName());
            }
        }

        private static ModuleDescriptor describe(String name, Path jar) {
            try {
                return ModuleFinder.of(jar).findAll().stream()
                        .map(ModuleReference::descriptor)
                        .findFirst()
                        .orElseThrow(() -> refused(name, "the jar " + jar.getFileName() + " is no module"));
            } catch (FindException | SecurityException e) {
                // its message holds the path of the folder, which is configuration
                throw refused(name, "the jar " + jar.getFileName() + " cannot be read as a module ("
                        + (e.getCause() == null ? e : e.getCause()).getClass().getName() + ")");
            }
        }

        // a plug-in says what it requires, and of dc's modules it requires the plug-in API alone
        private void check(String name, Path jar, ModuleDescriptor module) {
            if (module.isAutomatic()) {
                if (module.provides().stream().anyMatch(provided -> KINDS.stream()
                        .anyMatch(kind -> kind.service().getName().equals(provided.service())))) {
                    throw refused(name, "the jar " + jar.getFileName() + " gives dc a provider and has no"
                            + " module-info: a plug-in is a named module, which says what it requires");
                }
                return;
            }
            for (ModuleDescriptor.Requires requires : module.requires()) {
                String required = requires.name();
                if (required.startsWith(DC) && !required.equals(API)
                        && dc.configuration().findModule(required).isPresent()) {
                    throw refused(name, "the module " + module.name() + " requires " + required + ": a plug-in"
                            + " requires no module of dc but " + API);
                }
            }
        }

        // every provider of the kind is made and gives its name, once, before anything is installed
        private <S> void add(String name, ModuleLayer layer, Kind<S> kind, List<String> gives) {
            List<ServiceLoader.Provider<S>> found;
            try {
                found = Providers.of(layer, kind.service());
            } catch (ServiceConfigurationError | LinkageError e) {
                throw refused(name, "a " + kind.what() + " cannot be loaded: it failed with " + thrown(e));
            }
            for (ServiceLoader.Provider<S> provider : found) {
                String type = provider.type().getName();
                S made;
                String given = null;
                try {
                    made = provider.get();
                    if (kind.name() != null) {
                        given = kind.name().apply(made);
                    }
                } catch (ServiceConfigurationError | RuntimeException | LinkageError e) {
                    throw refused(name, "the " + kind.what() + " " + type + " cannot be made: it failed with "
                            + thrown(e));
                }
                keep(made);
                if (kind.namespace() == null) {
                    gives.add(kind.what() + " " + type);
                    continue;
                }
                if (given == null || given.isBlank()) {
                    throw refused(name, "the " + kind.what() + " " + type + " gives no name");
                }
                String other = taken.get(kind.namespace())
                        .putIfAbsent(given, "the " + kind.what() + " of plug-in '" + name + "'");
                if (other != null) {
                    throw refused(name, "the " + kind.what() + " '" + given + "' has the name of " + other);
                }
                if (made instanceof ProcessorProvider processor) {
                    checkProcessor(name, given, processor);
                }
                gives.add(kind.what() + " " + given);
            }
        }

        // dc makes the processor of a process step itself, so it must be allowed to
        private static void checkProcessor(String name, String given, ProcessorProvider provider) {
            Class<? extends Processor> processor;
            try {
                processor = provider.processorClass();
            } catch (RuntimeException | LinkageError e) {
                throw refused(name, "the processor '" + given + "' gives no class: it failed with " + thrown(e));
            }
            if (processor == null) {
                throw refused(name, "the processor '" + given + "' gives no class");
            }
            Module core = LanguageFeatures.class.getModule();
            String packageName = processor.getPackageName();
            Module module = processor.getModule();
            if (!Modifier.isPublic(processor.getModifiers())
                    || !(module.isExported(packageName, core) || module.isOpen(packageName, core))) {
                throw refused(name, "dc cannot make the processor " + processor.getName() + ": the class must be"
                        + " public and its package exported or open to dc");
            }
        }
    }
}
