package io.descoped.dc.core.fetch;

import io.descoped.dc.api.fetch.FetchInfo;
import io.descoped.dc.api.fetch.FetcherOption;
import io.descoped.dc.api.fetch.FetcherProvider;
import io.descoped.dc.api.internal.Providers;
import io.descoped.dc.api.model.FeatureVersion;
import io.descoped.dc.api.model.Template;
import io.descoped.dc.core.language.LanguageWords;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.ServiceConfigurationError;
import java.util.ServiceLoader;
import java.util.Set;
import java.util.TreeMap;

/**
 * The fetchers deployments give specifications: the providers of {@link FetcherProvider}, dc's own and those of the
 * installed plug-ins, loaded once, each found by its name. A {@code fetch with} is looked up among them only, so a specification
 * never names a class and nothing is called by reflection. Each provider is a feature of the language, with its
 * version. Two providers of one name, a name of a provider or an option that the text cannot write as a name, the name
 * {@code http} (dc's own fetcher, part of {@code api 1}), a name that is a word of the language or the name of one of
 * its features ({@link LanguageWords}), and an option named twice, are refused: {@link #installed()} throws, with an
 * error that names it, every time it is asked, so no specification is checked or run with the providers in that state.
 */
public final class FetcherProviders {

    private final Map<String, Provider> byName;

    /**
     * A provider as it was read once: the provider itself, its version, what it is for, and its options.
     *
     * @param provider the provider
     * @param version  its version
     * @param meaning  what its fetcher is for
     * @param options  its options, in order
     */
    private record Provider(FetcherProvider provider, FeatureVersion version, String meaning,
                            List<FetcherOption> options) {
    }

    private FetcherProviders(Map<String, Provider> byName) {
        this.byName = Collections.unmodifiableMap(byName);
    }

    // loaded once; a problem with the providers is kept and reported on every use
    private static final class Installed {
        private static final FetcherProviders PROVIDERS;
        private static final IllegalStateException FAILURE;

        static {
            FetcherProviders providers = null;
            IllegalStateException failure = null;
            try {
                providers = of(Providers.of(FetcherProvider.class).stream().map(ServiceLoader.Provider::get).toList());
            } catch (IllegalStateException e) {
                failure = e;
            } catch (ServiceConfigurationError e) {
                failure = new IllegalStateException("A fetcher provider cannot be loaded: " + e.getMessage(), e);
            } catch (RuntimeException e) {
                failure = new IllegalStateException("A fetcher provider cannot be loaded: it failed with "
                        + e.getClass().getName(), e);
            }
            PROVIDERS = providers;
            FAILURE = failure;
        }

        private Installed() {
        }
    }

    /**
     * The fetchers of the providers dc has.
     *
     * @return the fetchers
     * @throws IllegalStateException if the providers are refused (see the class)
     */
    public static FetcherProviders installed() {
        if (Installed.FAILURE != null) {
            throw new IllegalStateException(Installed.FAILURE.getMessage(), Installed.FAILURE);
        }
        return Installed.PROVIDERS;
    }

    /**
     * The fetchers of the given providers.
     *
     * @param providers the providers
     * @return the fetchers
     * @throws IllegalStateException if the providers are refused (see the class)
     */
    public static FetcherProviders of(List<FetcherProvider> providers) {
        Map<String, Provider> byName = new TreeMap<>();
        for (FetcherProvider provider : providers) {
            String name;
            FeatureVersion version;
            String meaning;
            List<FetcherOption> options;
            try {
                name = provider.name();
                version = provider.version();
                meaning = provider.meaning();
                options = provider.options();
            } catch (RuntimeException e) {
                // the provider's message is not shown: the class of the failure says what went wrong
                throw new IllegalStateException("A fetcher provider cannot be read: " + provider.getClass().getName()
                        + " failed with " + e.getClass().getName(), e);
            }
            requireName(provider, name);
            if (version == null || meaning == null) {
                throw new IllegalStateException("The fetcher provider '" + name + "' gives no version or no meaning");
            }
            if (byName.containsKey(name)) {
                throw new IllegalStateException("Two fetcher providers give the name '" + name + "'");
            }
            byName.put(name, new Provider(provider, version, meaning, options(name, options)));
        }
        return new FetcherProviders(byName);
    }

    // a provider's name is a name, and none dc or the language has
    private static void requireName(FetcherProvider provider, String name) {
        if (!Template.isName(name)) {
            throw new IllegalStateException("A fetcher provider's name is not a name: "
                    + provider.getClass().getName() + " gives " + (name == null ? "none" : "'" + name + "'"));
        }
        if (FetchInfo.HTTP.equals(name) || LanguageWords.taken(name)) {
            throw new IllegalStateException("A fetcher provider's name is http, dc's own fetcher, a word of the"
                    + " language or the name of one of its features, which no feature may take: '" + name
                    + "' (" + provider.getClass().getName() + ")");
        }
    }

    // a copy of a provider's options, each with a name of its own
    private static List<FetcherOption> options(String name, List<FetcherOption> options) {
        List<FetcherOption> copy = List.copyOf(options == null ? List.of() : options);
        Set<String> seen = new HashSet<>();
        for (FetcherOption option : copy) {
            if (!Template.isName(option.name()) || !seen.add(option.name())) {
                throw new IllegalStateException("The fetcher provider '" + name + "' gives an option whose name"
                        + " is not a name, or gives one twice: '" + option.name() + "'");
            }
        }
        return copy;
    }

    /**
     * A provider by its name.
     *
     * @param name the name
     * @return the provider, or empty when none has the name
     */
    public Optional<FetcherProvider> find(String name) {
        return Optional.ofNullable(byName.get(name)).map(Provider::provider);
    }

    /**
     * Whether a provider of the name is installed.
     *
     * @param name the name
     * @return {@code true} when one is
     */
    public boolean hasProvider(String name) {
        return byName.containsKey(name);
    }

    /**
     * The options of a provider, in the order it gave them.
     *
     * @param name the name of the provider
     * @return the options; empty when there is no such provider
     */
    public List<FetcherOption> options(String name) {
        Provider found = byName.get(name);
        return found == null ? List.of() : found.options();
    }

    /**
     * Each provider as a feature of the language: its name, its version, what its fetcher is for and its options,
     * sorted by name.
     *
     * @return the providers
     */
    public List<Described> described() {
        List<Described> described = new ArrayList<>();
        byName.forEach((name, provider) -> described.add(new Described(name, provider.version(), provider.meaning(),
                provider.options())));
        return List.copyOf(described);
    }

    /**
     * A provider as a feature of the language.
     *
     * @param name    the name of the provider
     * @param version its version
     * @param meaning what its fetcher is for
     * @param options its options
     */
    public record Described(String name, FeatureVersion version, String meaning, List<FetcherOption> options) {
    }
}
