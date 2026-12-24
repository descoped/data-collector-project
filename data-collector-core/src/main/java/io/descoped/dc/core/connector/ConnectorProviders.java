package io.descoped.dc.core.connector;

import io.descoped.dc.api.connector.ConnectorProvider;
import io.descoped.dc.api.grammar.FeatureGrammar;
import io.descoped.dc.api.internal.Providers;
import io.descoped.dc.api.model.FeatureVersion;
import io.descoped.dc.core.language.ProviderReader;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.ServiceConfigurationError;
import java.util.ServiceLoader;
import java.util.TreeMap;

/**
 * The connectors deployments give specifications: the providers of {@link ConnectorProvider}, those of the installed
 * plug-ins, loaded once, each found by its name. A text names a connector by its feature's name only, so a
 * specification never names a class and nothing is called by reflection. Each provider is a feature of the language,
 * with its version and its words ({@link ConnectorProvider#grammar()}), read once. Two providers of one name, a name the
 * text cannot write as a name, a name that is a word of the language or the name of one of its features, and a
 * provider that gives no title or no words are refused: {@link #installed()} throws, with an error that names it,
 * every time it is asked, so no specification is checked or run with the providers in that state. Whether the words
 * keep the rules of a connector is the language's to say, when the features are made one language.
 */
public final class ConnectorProviders {

    private final Map<String, Provider> byName;

    /**
     * A provider as it was read once.
     *
     * @param provider the provider
     * @param version  its version
     * @param title    its title
     * @param meaning  what it reads
     * @param grammar  its words
     */
    private record Provider(ConnectorProvider provider, FeatureVersion version, String title, String meaning,
                            FeatureGrammar grammar) {
    }

    private record Read(String title, FeatureGrammar grammar) {
    }

    private ConnectorProviders(Map<String, Provider> byName) {
        this.byName = Collections.unmodifiableMap(byName);
    }

    // loaded once; a problem with the providers is kept and reported on every use
    private static final class Installed {
        private static final ConnectorProviders PROVIDERS;
        private static final IllegalStateException FAILURE;

        static {
            ConnectorProviders providers = null;
            IllegalStateException failure = null;
            try {
                providers = of(Providers.of(ConnectorProvider.class).stream().map(ServiceLoader.Provider::get)
                        .toList());
            } catch (IllegalStateException e) {
                failure = e;
            } catch (ServiceConfigurationError e) {
                failure = new IllegalStateException("A connector provider cannot be loaded: " + e.getMessage(), e);
            } catch (RuntimeException e) {
                failure = new IllegalStateException("A connector provider cannot be loaded: it failed with "
                        + e.getClass().getName(), e);
            }
            PROVIDERS = providers;
            FAILURE = failure;
        }

        private Installed() {
        }
    }

    /**
     * The connectors of the providers dc has.
     *
     * @return the connectors
     * @throws IllegalStateException if the providers are refused (see the class)
     */
    public static ConnectorProviders installed() {
        if (Installed.FAILURE != null) {
            throw new IllegalStateException(Installed.FAILURE.getMessage(), Installed.FAILURE);
        }
        return Installed.PROVIDERS;
    }

    /**
     * The connectors of the given providers.
     *
     * @param providers the providers
     * @return the connectors
     * @throws IllegalStateException if the providers are refused (see the class)
     */
    public static ConnectorProviders of(List<ConnectorProvider> providers) {
        Map<String, Provider> byName = new TreeMap<>();
        ProviderReader reader = new ProviderReader("connector");
        for (ConnectorProvider provider : providers) {
            ProviderReader.Read<Read> read = reader.read(provider, provider::name, provider::version,
                    provider::meaning, () -> new Read(provider.title(), provider.grammar()));
            Read gives = read.gives();
            if (gives.title() == null || gives.grammar() == null) {
                throw new IllegalStateException("The connector provider '" + read.name() + "' provides no title or no"
                        + " keywords");
            }
            byName.put(read.name(), new Provider(provider, read.version(), gives.title(), read.meaning(),
                    gives.grammar()));
        }
        return new ConnectorProviders(byName);
    }

    /**
     * A provider by its name.
     *
     * @param name the name
     * @return the provider, or empty when none has the name
     */
    public Optional<ConnectorProvider> find(String name) {
        return Optional.ofNullable(byName.get(name)).map(Provider::provider);
    }

    /**
     * The providers, sorted by name.
     *
     * @return the providers
     */
    public List<ConnectorProvider> providers() {
        return byName.values().stream().map(Provider::provider).toList();
    }

    /**
     * The words of a provider, as it gave them once.
     *
     * @param name the name of the provider
     * @return the words, or empty when none has the name
     */
    public Optional<FeatureGrammar> grammar(String name) {
        return Optional.ofNullable(byName.get(name)).map(Provider::grammar);
    }

    /**
     * Each provider as a feature of the language: its name, version, title, meaning and words, sorted by name.
     *
     * @return the providers
     */
    public List<Described> described() {
        List<Described> described = new ArrayList<>();
        byName.forEach((name, provider) -> described.add(new Described(name, provider.version(), provider.title(),
                provider.meaning(), provider.grammar())));
        return List.copyOf(described);
    }

    /**
     * A provider as a feature of the language.
     *
     * @param name    its name
     * @param version its version
     * @param title   its title
     * @param meaning what it reads
     * @param grammar its words
     */
    public record Described(String name, FeatureVersion version, String title, String meaning,
                            FeatureGrammar grammar) {
    }
}
