package io.descoped.dc.testkit.plugin;

import io.descoped.dc.api.connector.ConnectorProvider;
import io.descoped.dc.api.fetch.FetcherProvider;
import io.descoped.dc.api.function.FunctionProvider;
import io.descoped.dc.api.internal.Plugin;
import io.descoped.dc.api.internal.PluginException;
import io.descoped.dc.api.internal.PluginLoader;
import io.descoped.dc.api.internal.Providers;
import io.descoped.dc.api.query.QueryLanguage;
import io.descoped.dc.api.signing.SignerProvider;
import io.descoped.dc.dsl.BuiltIn;
import io.descoped.dc.dsl.language.Feature;
import io.descoped.dc.dsl.language.FeatureDocument;
import io.descoped.dc.dsl.language.Language;
import io.descoped.dc.dsl.model.ProvidedFeatures;
import io.descoped.dc.testkit.language.FeatureDocuments;

import java.lang.module.ModuleDescriptor;
import java.lang.module.ResolvedModule;
import java.net.URI;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.ServiceLoader;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.fail;

/**
 * Loads a plug-in under test as dc's server loads it from its folder, and fails as the server's start would fail: its
 * module read from where the test has it (its classes, or its jar) into a module layer of its own, beside the modules
 * of the test, which stand for dc's, and checked by the server's own loader. The checks are the server's: the module
 * is a named module that requires no module of dc but the plug-in API; it says with {@code provides} what it gives,
 * and gives something; every provider is made and gives a name that no other provider has; and dc can make a
 * processor's class, which is public and whose package is exported or open to dc. Of the JDK it requires only the
 * modules the Java runtime of dc's image holds for plug-ins ({@code PluginLoader.JDK_MODULES}). The features of the
 * language it
 * gives must stand beside dc's as one language, and none takes the name of a feature every server has
 * ({@link FeatureDocuments#dcFeatures()}).
 * <p>
 * The plug-in's libraries are read from the modules of the test, where the server reads them from the plug-in's folder
 * or its own: a library the server does not have goes in the folder with the plug-in's jar. The plug-in's module must
 * be a module of the test, so the test runs on the module path:
 * <pre>{@code
 * @Test
 * void itLoadsAsTheServerLoadsIt() {
 *     assertEquals(List.of("query language lines"), PluginCheck.assertLoads("org.example.dc.lines"));
 * }
 * }</pre>
 */
public final class PluginCheck {

    private PluginCheck() {
    }

    /**
     * Loads the plug-in whose module is named, as the server loads it, and fails as the server would refuse it.
     *
     * @param module the name of the plug-in's module
     * @return what it gives dc, each as its kind and its name, as the server logs it
     */
    public static List<String> assertLoads(String module) {
        ResolvedModule resolved = ModuleLayer.boot().configuration().findModule(module).orElse(null);
        if (resolved == null) {
            return fail("The module " + module + " is not a module of the test: a plug-in's tests run on the module"
                    + " path, where its module is read from its classes or its jar");
        }
        URI location = resolved.reference().location().orElse(null);
        if (location == null || !"file".equals(location.getScheme())) {
            return fail("The module " + module + " is not read from a file: " + location);
        }
        List<String> beyond = beyondTheRuntime(resolved.reference().descriptor());
        if (!beyond.isEmpty()) {
            return fail("The server would refuse the plug-in: the module " + module + " requires " + beyond
                    + ", which the Java runtime of dc's image does not guarantee; of the JDK it contains "
                    + PluginLoader.JDK_MODULES.stream().sorted().toList());
        }
        try {
            Plugin plugin = PluginLoader.underTest(Set.of(module), PluginCheck::checkFeatures)
                    .add(module, List.of(Path.of(location)));
            return plugin.gives();
        } catch (PluginException e) {
            return fail("The server would refuse the plug-in: " + e.getMessage());
        }
    }

    /**
     * The provider of a service that the named module gives, found as dc finds its providers: a test whose plug-in
     * exports nothing reaches the plug-in through its {@code provides} alone, so a plug-in that does not say it
     * provides the service has none, and the test fails.
     *
     * @param service the service, such as {@code QueryLanguage.class}
     * @param module  the name of the plug-in's module
     * @param <S>     the service's type
     * @return the provider, made
     */
    public static <S> S provider(Class<S> service, String module) {
        List<S> found = Providers.own(service).stream()
                .filter(provider -> module.equals(provider.type().getModule().getName()))
                .map(ServiceLoader.Provider::get)
                .toList();
        if (found.size() != 1) {
            return fail("The module " + module + " provides " + found.size() + " " + service.getName()
                    + ": it declares what it provides with provides in its module-info, and the test runs on the module"
                    + " path");
        }
        return found.getFirst();
    }

    // the modules of the JDK a module requires that the runtime of dc's image does not promise a plug-in
    static List<String> beyondTheRuntime(ModuleDescriptor descriptor) {
        return descriptor.requires().stream()
                .map(ModuleDescriptor.Requires::name)
                .filter(name -> name.startsWith("java.") || name.startsWith("jdk."))
                .filter(name -> !PluginLoader.JDK_MODULES.contains(name))
                .sorted()
                .toList();
    }

    // the features stand beside the built-in ones as one language, none named as a feature every server has but by
    // its own provider, and each feature's document can be written
    private static void checkFeatures(List<QueryLanguage> languages, List<FunctionProvider> functions,
                                      List<SignerProvider> signers, List<FetcherProvider> fetchers,
                                      List<ConnectorProvider> connectors) {
        List<Feature> features = new ArrayList<>(BuiltIn.LANGUAGE.features());
        List<Feature> provided = new ArrayList<>();
        languages.forEach(language -> provided.add(taken(ProvidedFeatures.of(language), language)));
        functions.forEach(provider -> provided.add(taken(ProvidedFeatures.of(provider), provider)));
        signers.forEach(provider -> provided.add(taken(ProvidedFeatures.of(provider), provider)));
        fetchers.forEach(provider -> provided.add(taken(ProvidedFeatures.of(provider), provider)));
        connectors.forEach(provider -> provided.add(taken(ProvidedFeatures.of(provider), provider)));
        features.addAll(provided);
        try {
            new Language(features);
        } catch (IllegalArgumentException e) {
            throw new IllegalStateException("its features cannot be loaded alongside dc's: " + e.getMessage());
        }
        provided.forEach(FeatureDocument::json);
    }

    private static Feature taken(Feature feature, Object provider) {
        Map<String, String> dc = FeatureDocuments.dcFeatures();
        String owner = dc.get(feature.name());
        if (owner != null && !owner.equals(provider.getClass().getName())) {
            throw new IllegalStateException("the feature " + feature.use() + " has the name of a built-in feature of"
                    + " every dc server, by " + owner);
        }
        return feature;
    }
}
