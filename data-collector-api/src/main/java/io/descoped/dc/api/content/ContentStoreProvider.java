package io.descoped.dc.api.content;

import io.descoped.dc.api.internal.NamedProviders;

import java.util.Map;
import java.util.Objects;
import java.util.ServiceConfigurationError;
import java.util.Set;

/**
 * The service interface of a content store provider: it creates a {@link ContentStore} from configuration, and dc
 * chooses it by its {@link #name()} ({@code data.collector.content.store}, such as {@code rawdata}).
 *
 * <p>A provider is a service: it is registered with {@code provides} in its {@code module-info.java} and in
 * {@code META-INF/services}, and it has a public constructor without parameters. This module declares {@code uses} for
 * it, so a provider module on the module path is resolved without being required.
 * <p>dc makes every installed provider to read its name, also to choose another one, so the constructor and
 * {@link #name()} are cheap and do no I/O: the work belongs in {@link #initialize(Map)}. A provider whose constructor or
 * {@code name()} fails stops the choice of any provider, with a {@link ServiceConfigurationError} that names its class.
 */
public interface ContentStoreProvider {

    /**
     * The name dc chooses the provider by; unique among the content store providers.
     *
     * @return the name, not blank
     */
    String name();

    /**
     * The configuration keys the provider requires; {@link #open(String, Map)} checks that each is there before it
     * calls {@link #initialize(Map)}. Optional keys are not listed.
     *
     * @return the required keys; empty by default
     */
    default Set<String> configurationKeys() {
        return Set.of();
    }

    /**
     * Creates the content store.
     *
     * @param configuration an unmodifiable map that holds every required key, and any optional ones
     * @return the store
     */
    ContentStore initialize(Map<String, String> configuration);

    /**
     * Creates a content store that works beside another store this provider made from the same configuration, in the
     * same process: the recovery's, which copies a topic of the first store to another topic of the same storage.
     * What two stores of the provider may not share, such as a folder their writes are buffered in, the provider gives
     * this one apart, by its purpose; the storage itself is the same. By default {@link #initialize(Map)}, for a
     * provider whose stores share nothing of the kind.
     *
     * @param configuration an unmodifiable map that holds every required key, and any optional ones
     * @param purpose       what the store is for, lower case words joined by {@code -}, such as {@code recovery}
     * @return the store
     */
    default ContentStore initializeBeside(Map<String, String> configuration, String purpose) {
        return initialize(configuration);
    }

    /**
     * Creates the content store of the provider of a name.
     *
     * @param name          the name of the provider
     * @param configuration the configuration the provider is given
     * @return the store
     * @throws NullPointerException      if the name, the configuration, or a key or a value of it is {@code null}
     * @throws IllegalArgumentException  if the name is blank, no provider has it, or the configuration lacks a key the
     *                                   provider requires
     * @throws ServiceConfigurationError if more than one provider has the name, or a provider cannot be loaded
     */
    static ContentStore open(String name, Map<String, String> configuration) {
        return NamedProviders.open(ContentStoreProvider.class, ContentStoreProvider::name,
                ContentStoreProvider::configurationKeys, ContentStoreProvider::initialize, name, configuration);
    }

    /**
     * Creates a content store of the provider of a name that works beside the one {@link #open(String, Map)} gives on
     * the same configuration ({@link #initializeBeside(Map, String)}).
     *
     * @param name          the name of the provider
     * @param purpose       what the store is for, lower case words joined by {@code -}, such as {@code recovery}
     * @param configuration the configuration the provider is given
     * @return the store
     * @throws NullPointerException      if the name, the purpose, the configuration, or a key or a value of it is
     *                                   {@code null}
     * @throws IllegalArgumentException  if the purpose is not lower case words joined by {@code -}, the name is blank,
     *                                   no provider has it, or the configuration lacks a key the provider requires
     * @throws ServiceConfigurationError if more than one provider has the name, or a provider cannot be loaded
     */
    static ContentStore openBeside(String name, String purpose, Map<String, String> configuration) {
        // lower case words joined by -, checked without a repeated group, which the JDK's regex recurses on
        if (!Objects.requireNonNull(purpose, "purpose").matches("[a-z0-9-]+") || purpose.startsWith("-")
                || purpose.endsWith("-") || purpose.contains("--")) {
            throw new IllegalArgumentException("The purpose of a store beside another is not lower case words joined"
                    + " by -");
        }
        return NamedProviders.open(ContentStoreProvider.class, ContentStoreProvider::name,
                ContentStoreProvider::configurationKeys,
                (provider, configured) -> provider.initializeBeside(configured, purpose), name, configuration);
    }
}
