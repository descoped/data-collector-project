package io.descoped.dc.api.internal;

import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.ServiceConfigurationError;
import java.util.ServiceLoader;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.BiFunction;
import java.util.function.Function;

/**
 * The providers of a service that are chosen by a name they give and made from configuration: the content stores and
 * the stores of host state. The providers are found with {@link ServiceLoader} (the thread's context class loader, and
 * the named modules of the boot layer); this module declares {@code uses} for each service it loads.
 */
public final class NamedProviders {

    private NamedProviders() {
    }

    /**
     * The names of the providers of a service.
     *
     * @param service the service
     * @param name    the name a provider gives
     * @param <P>     the service's type
     * @return an unmodifiable set of the names, sorted; a name more than one provider gives is in it once
     */
    public static <P> Set<String> names(Class<P> service, Function<P, String> name) {
        Set<String> names = new TreeSet<>();
        providers(service).forEach(provider -> names.add(name.apply(provider)));
        return Collections.unmodifiableSet(names);
    }

    /**
     * The provider of a service that gives a name, and what it makes of the configuration.
     *
     * @param service           the service
     * @param name              the name a provider gives
     * @param configurationKeys the keys a provider requires
     * @param initialize        what a provider makes of the configuration
     * @param wanted            the name of the provider to use
     * @param configuration     the configuration, which the provider is given as an unmodifiable copy
     * @param <P>               the service's type
     * @param <R>               what a provider makes
     * @return what the provider made
     * @throws NullPointerException      if the name, the configuration, or a key or a value of it is {@code null}
     * @throws IllegalArgumentException  if the name is blank, no provider gives it, or the configuration lacks a key
     *                                   the provider requires
     * @throws ServiceConfigurationError if more than one provider gives the name
     */
    public static <P, R> R open(Class<P> service, Function<P, String> name, Function<P, Set<String>> configurationKeys,
                                BiFunction<P, Map<String, String>, R> initialize, String wanted,
                                Map<String, String> configuration) {
        Objects.requireNonNull(wanted, "providerName");
        Map<String, String> copy = Map.copyOf(Objects.requireNonNull(configuration, "configuration"));
        if (wanted.isBlank()) {
            throw new IllegalArgumentException("providerName is blank");
        }
        List<P> providers = providers(service);
        List<P> named = providers.stream().filter(provider -> wanted.equals(name.apply(provider))).toList();
        if (named.isEmpty()) {
            Set<String> names = new TreeSet<>();
            providers.forEach(provider -> names.add(name.apply(provider)));
            throw new IllegalArgumentException("No provider named '" + wanted + "'; available: " + names);
        }
        if (named.size() > 1) {
            throw new ServiceConfigurationError("More than one provider named '" + wanted + "': "
                    + named.stream().map(provider -> provider.getClass().getName()).toList());
        }
        P provider = named.getFirst();
        Set<String> missing = new LinkedHashSet<>(configurationKeys.apply(provider));
        missing.removeAll(copy.keySet());
        if (!missing.isEmpty()) {
            throw new IllegalArgumentException("Provider '" + wanted + "' is missing configuration: " + missing);
        }
        return initialize.apply(provider, copy);
    }

    private static <P> List<P> providers(Class<P> service) {
        return ServiceLoader.load(service).stream().map(ServiceLoader.Provider::get).toList();
    }
}
