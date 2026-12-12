package io.descoped.dc.api.internal;

import io.descoped.dc.api.Processor;
import io.descoped.dc.api.ProcessorProvider;
import io.descoped.dc.api.connector.ConnectorProvider;
import io.descoped.dc.api.content.ContentStoreInitializer;
import io.descoped.dc.api.draft.ApiDocumentReader;
import io.descoped.dc.api.fetch.FetcherProvider;
import io.descoped.dc.api.function.FunctionProvider;
import io.descoped.dc.api.limits.HostStateStoreInitializer;
import io.descoped.dc.api.observer.EngineObserver;
import io.descoped.dc.api.query.QueryLanguage;
import io.descoped.dc.api.signing.SignerProvider;

import java.lang.module.Configuration;
import java.lang.module.FindException;
import java.lang.module.ModuleDescriptor;
import java.lang.module.ModuleFinder;
import java.lang.module.ModuleReference;
import java.lang.module.ResolutionException;
import java.lang.reflect.Modifier;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.ServiceConfigurationError;
import java.util.ServiceLoader;
import java.util.Set;
import java.util.function.Function;

/**
 * Loads plug-ins as dc's server loads them: each plug-in's jar and the libraries it brings in a module layer of its
 * own, whose parent is dc's, so two plug-ins can bring two versions of a library, and a module dc has is taken from
 * dc. Every provider of a plug-in is made and checked before it is given back: its module is a named module that
 * requires no module of dc but the plug-in API and says with {@code provides} what it gives; every provider can be
 * made and gives a name that no provider of dc's or of a plug-in loaded before has; the features of the language stand
 * together (the {@link FeatureCheck} its caller gives: core's rules in the server); and dc can make a processor's
 * class. The server loads the plug-ins of its folder with it, and the test kit loads a plug-in under test the same
 * way.
 */
public final class PluginLoader {

    /**
     * The check that the features of the language that providers give stand together, which throws
     * {@link IllegalStateException} with a message in names of providers and classes when they do not.
     */
    @FunctionalInterface
    public interface FeatureCheck {

        /**
         * Checks the providers of the features of the language, dc's own and the plug-ins' so far.
         *
         * @param languages  the query languages
         * @param functions  the providers of functions
         * @param signers    the providers of signers
         * @param fetchers   the providers of fetchers
         * @param connectors the providers of connectors
         * @throws IllegalStateException if they cannot be the features of one language
         */
        void check(List<QueryLanguage> languages, List<FunctionProvider> functions, List<SignerProvider> signers,
                   List<FetcherProvider> fetchers, List<ConnectorProvider> connectors);
    }

    /**
     * The modules of the JDK that the Java runtime of dc's image holds for plug-ins, whether dc uses them or not: what
     * a plug-in may require of the JDK. The runtime may hold more, but only these are promised. The one list of them:
     * docs/developer/sdk.md (<em>The modules of the JDK</em>) names them, the image's {@code jlink} (the server's
     * {@code Dockerfile}) links them, which a test of the server holds to this list, and the test kit's
     * {@code PluginCheck} refuses a plug-in that requires another module of {@code java.*} or {@code jdk.*}.
     */
    public static final Set<String> JDK_MODULES = Set.of("java.base", "java.logging", "java.management",
            "java.naming", "java.net.http", "java.security.jgss", "java.security.sasl", "java.sql",
            "java.transaction.xa", "java.xml", "java.xml.crypto", "jdk.crypto.cryptoki", "jdk.crypto.ec",
            "jdk.unsupported");

    // the modules of dc are named under this, and a plug-in requires the API of them alone
    private static final String DC = "io.descoped.dc.";
    private static final String API = "io.descoped.dc.api";

    // the store of host state the server has itself, which is no provider
    private static final String LOCAL_STORE = "local";
    private static final String THE_JAR = "the jar ";

    // the kinds of provider; a name is unique within a namespace, and an engine observer has none
    private enum Namespace {
        FEATURE, CONTENT_STORE, HOST_STATE_STORE, PROCESSOR, DOCUMENT_READER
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
    private static final Kind<ApiDocumentReader> DOCUMENT_READER = new Kind<>(ApiDocumentReader.class,
            "reader of API documents", Namespace.DOCUMENT_READER, ApiDocumentReader::name);
    private static final Kind<EngineObserver> OBSERVER =
            new Kind<>(EngineObserver.class, "engine observer", null, null);

    private static final List<Kind<?>> KINDS = List.of(LANGUAGE, FUNCTIONS, SIGNERS, FETCHER, CONNECTOR, CONTENT_STORE,
            HOST_STATE_STORE, PROCESSOR, DOCUMENT_READER, OBSERVER);

    // the module that makes a processor of a process step
    private static final String CORE = "io.descoped.dc.core";

    private final ModuleLayer dc;
    private final FeatureCheck features;
    // the modules a plug-in's folder gives even where dc's layer has one by the name: the plug-in under test
    private final Set<String> fromFolder;
    private final Map<Namespace, Map<String, String>> taken = new EnumMap<>(Namespace.class);
    private final List<QueryLanguage> languages = new ArrayList<>();
    private final List<FunctionProvider> functions = new ArrayList<>();
    private final List<SignerProvider> signers = new ArrayList<>();
    private final List<FetcherProvider> fetchers = new ArrayList<>();
    private final List<ConnectorProvider> connectors = new ArrayList<>();

    private PluginLoader(ModuleLayer dc, Set<String> fromFolder, FeatureCheck features) {
        this.dc = dc;
        this.features = Objects.requireNonNull(features, "features");
        this.fromFolder = Set.copyOf(fromFolder);
        for (Namespace namespace : Namespace.values()) {
            taken.put(namespace, new HashMap<>());
        }
        taken.get(Namespace.HOST_STATE_STORE).put(LOCAL_STORE, "dc's own store of host state");
        KINDS.forEach(this::own);
    }

    /**
     * A loader of plug-ins beside dc as it runs: its layer is the one the plug-in API is in, and every provider of the
     * boot layer and the class path is dc's own.
     *
     * @param features the check that the features of the language stand together
     * @return the loader
     * @throws PluginException if dc is not on the module path
     */
    public static PluginLoader ofDc(FeatureCheck features) {
        return new PluginLoader(dcLayer(), Set.of(), features);
    }

    /**
     * A loader of a plug-in that is under test, beside the modules of the test: dc's layer is the boot layer, whose
     * providers are dc's own but those of the named modules, and a plug-in's folder gives those modules even though
     * the boot layer has them too.
     *
     * @param underTest the names of the modules under test, each read from the plug-in's folder
     * @param features  the check that the features of the language stand together
     * @return the loader
     * @throws PluginException if dc is not on the module path
     */
    public static PluginLoader underTest(Set<String> underTest, FeatureCheck features) {
        return new PluginLoader(dcLayer(), Objects.requireNonNull(underTest, "underTest"), features);
    }

    private static ModuleLayer dcLayer() {
        ModuleLayer layer = ProcessorProvider.class.getModule().getLayer();
        if (layer == null) {
            throw new PluginException("Plug-ins need dc on the module path");
        }
        return layer;
    }

    private <S> void own(Kind<S> kind) {
        if (kind.namespace() == null) {
            return;
        }
        for (ServiceLoader.Provider<S> provider : Providers.own(kind.service())) {
            if (fromFolder.contains(provider.type().getModule().getName())) {
                continue;
            }
            S made = provider.get();
            keep(made);
            taken.get(kind.namespace()).put(kind.name().apply(made), "dc's own " + kind.what());
        }
    }

    // the providers of the language's features are checked together, by the feature check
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

    /**
     * Loads a plug-in and checks it, beside dc and the plug-ins this loader loaded before.
     *
     * @param name the name of the plug-in, as its folder's
     * @param jars its jar and its libraries; a folder of classes with a {@code module-info.class} is read as a jar is
     * @return the plug-in
     * @throws PluginException if it cannot be loaded, or is not as a plug-in must be
     */
    public Plugin add(String name, List<Path> jars) {
        if (jars.isEmpty()) {
            throw refused(name, "holds no jar");
        }
        ModuleLayer layer = layer(name, jars);
        List<String> gives = new ArrayList<>();
        KINDS.forEach(kind -> add(name, layer, kind, gives));
        if (gives.isEmpty()) {
            throw refused(name, "gives dc no provider: its module says what it provides with `provides` in its"
                    + " module-info, and a module dc has already is taken from dc");
        }
        try {
            features.check(List.copyOf(languages), List.copyOf(functions), List.copyOf(signers),
                    List.copyOf(fetchers), List.copyOf(connectors));
        } catch (IllegalStateException e) {
            // the check's own words, in names of providers and classes; never the cause
            throw refused(name, e.getMessage());
        } catch (RuntimeException | LinkageError e) {
            throw refused(name, "a provider of a feature of the language failed with " + thrown(e));
        }
        return new Plugin(name, layer, gives);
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
            // a module dc has is dc's: the plug-in's copy is not read, but for the plug-in under test
            if (parent.findModule(module.name()).isEmpty() || fromFolder.contains(module.name())) {
                check(name, jar, module);
                roots.add(module.name());
            }
        }
        try {
            ModuleFinder folder = ModuleFinder.of(jars.toArray(Path[]::new));
            // the folder first only for the plug-in under test, whose module the boot layer of its test has too
            Configuration resolved = fromFolder.isEmpty()
                    ? parent.resolve(ModuleFinder.of(), folder, roots)
                    : parent.resolve(folder, ModuleFinder.of(), roots);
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
                    .orElseThrow(() -> refused(name, THE_JAR + jar.getFileName() + " is no module"));
        } catch (FindException | SecurityException e) {
            // its message holds the path of the folder, which is configuration
            throw refused(name, THE_JAR + jar.getFileName() + " cannot be read as a module ("
                    + (e.getCause() == null ? e : e.getCause()).getClass().getName() + ")");
        }
    }

    // a plug-in says what it requires, and of dc's modules it requires the plug-in API alone
    private void check(String name, Path jar, ModuleDescriptor module) {
        if (module.isAutomatic()) {
            if (module.provides().stream().anyMatch(provided -> KINDS.stream()
                    .anyMatch(kind -> kind.service().getName().equals(provided.service())))) {
                throw refused(name, THE_JAR + jar.getFileName() + " gives dc a provider and has no"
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

    // dc makes the processor of a process step itself, so it must be allowed to: the class is public, and its package
    // exported or open to dc's core, as the plug-in's module says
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
        String packageName = processor.getPackageName();
        ModuleDescriptor module = processor.getModule().getDescriptor();
        boolean reached = module == null || module.isOpen()
                || module.exports().stream()
                .anyMatch(exported -> reaches(exported.source(), exported.targets(), packageName))
                || module.opens().stream()
                .anyMatch(opened -> reaches(opened.source(), opened.targets(), packageName));
        if (!Modifier.isPublic(processor.getModifiers()) || !reached) {
            throw refused(name, "dc cannot make the processor " + processor.getName() + ": the class must be"
                    + " public and its package exported or open to dc");
        }
    }

    // a package exported or opened to every module, or to dc's core
    private static boolean reaches(String source, Set<String> targets, String packageName) {
        return source.equals(packageName) && (targets.isEmpty() || targets.contains(CORE));
    }

    private static PluginException refused(String plugin, String why) {
        return new PluginException("Plug-in '" + plugin + "': " + why);
    }

    // the class of what a plug-in threw; its message is never shown
    private static String thrown(Throwable e) {
        Throwable cause = e instanceof ServiceConfigurationError && e.getCause() != null ? e.getCause() : e;
        return cause.getClass().getName();
    }
}
