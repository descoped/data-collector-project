package io.descoped.dc.api.limits;

import io.descoped.dc.api.internal.NamedProviders;

import java.util.Map;
import java.util.ServiceConfigurationError;
import java.util.Set;

/**
 * The service interface of a provider of a {@link HostStateStore}: it opens a store from the configuration, and dc
 * chooses it by its {@link #name()} ({@code data.collector.limits.store}, such as {@code postgres}). A provider only
 * stores: what the records mean is the host limiter's. The server opens its own store, {@code local} (LMDB), when the
 * setting names no other. A provider registers with {@code provides} in its {@code module-info} and in
 * {@code META-INF/services}, has a public constructor without parameters, and is a runtime dependency of the server,
 * never {@code requires}d: this module declares {@code uses} for it.
 * <p>
 * dc makes every installed provider to read its name, also to choose another one or to list the names, so the
 * constructor and {@link #name()} are cheap and do no I/O: the work belongs in {@link #initialize(Map)}. A provider
 * whose constructor or {@code name()} fails stops the choice of any provider, with a {@link ServiceConfigurationError}
 * that names its class.
 * <p>
 * A store that cannot be opened throws: the server does not start without the store it was told to use. A secret the
 * store needs (a password) is read with the secrets client, never from dc's configuration, and never reaches a log
 * or a message.
 */
public interface HostStateStoreInitializer {

    /**
     * The name dc chooses the provider by; unique among the providers of a store of host state.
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
     * Opens the store.
     *
     * @param configuration an unmodifiable map that holds every required key, and any optional ones
     * @return the store
     */
    HostStateStore initialize(Map<String, String> configuration);

    /**
     * The names of the providers there are.
     *
     * @return an unmodifiable set of the names, sorted
     * @throws ServiceConfigurationError if a provider cannot be loaded
     */
    static Set<String> names() {
        return NamedProviders.names(HostStateStoreInitializer.class, HostStateStoreInitializer::name);
    }

    /**
     * Opens the store of the provider of a name.
     *
     * @param name          the name of the provider
     * @param configuration the configuration the provider is given
     * @return the store
     * @throws NullPointerException      if the name, the configuration, or a key or a value of it is {@code null}
     * @throws IllegalArgumentException  if the name is blank, no provider has it, or the configuration lacks a key the
     *                                   provider requires
     * @throws ServiceConfigurationError if more than one provider has the name, or a provider cannot be loaded
     */
    static HostStateStore open(String name, Map<String, String> configuration) {
        return NamedProviders.open(HostStateStoreInitializer.class, HostStateStoreInitializer::name,
                HostStateStoreInitializer::configurationKeys, HostStateStoreInitializer::initialize, name,
                configuration);
    }
}
