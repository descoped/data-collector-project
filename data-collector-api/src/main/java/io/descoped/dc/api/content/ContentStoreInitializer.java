package io.descoped.dc.api.content;

import io.descoped.dc.api.internal.NamedProviders;

import java.util.Map;
import java.util.ServiceConfigurationError;
import java.util.Set;

/**
 * The service interface of a content store provider: it creates a {@link ContentStore} from configuration, and dc
 * chooses it by its {@link #name()} ({@code content.stream.connector}, such as {@code rawdata}).
 *
 * <p>A provider is a service: it is registered with {@code provides} in its {@code module-info.java} and in
 * {@code META-INF/services}, and it has a public constructor without parameters. This module declares {@code uses} for
 * it, so a provider module on the module path is resolved without being required.
 * <p>dc makes every installed provider to read its name, also to choose another one, so the constructor and
 * {@link #name()} are cheap and do no I/O: the work belongs in {@link #initialize(Map)}. A provider whose constructor or
 * {@code name()} fails stops the choice of any provider, with a {@link ServiceConfigurationError} that names its class.
 */
public interface ContentStoreInitializer {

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
        return NamedProviders.open(ContentStoreInitializer.class, ContentStoreInitializer::name,
                ContentStoreInitializer::configurationKeys, ContentStoreInitializer::initialize, name, configuration);
    }
}
