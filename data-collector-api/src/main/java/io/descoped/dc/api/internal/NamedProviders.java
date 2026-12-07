package io.descoped.dc.api.internal;

import java.util.ArrayList;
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
 * <p>
 * Every provider is made to read its name, so a provider whose constructor or {@code name()} fails stops the choice of
 * any provider (fail closed), with a {@link ServiceConfigurationError} that names the provider's class.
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
     * @throws ServiceConfigurationError if a provider cannot be loaded or cannot give its name
     */
    public static <P> Set<String> names(Class<P> service, Function<P, String> name) {
        return names(service, name, found(service));
    }

    static <P> Set<String> names(Class<P> service, Function<P, String> name, List<ServiceLoader.Provider<P>> found) {
        Set<String> names = new TreeSet<>();
        providers(service, name, found).forEach(named -> names.add(named.name()));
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
     * @throws ServiceConfigurationError if more than one provider gives the name, or a provider cannot be loaded or
     *                                   cannot give its name
     */
    public static <P, R> R open(Class<P> service, Function<P, String> name, Function<P, Set<String>> configurationKeys,
                                BiFunction<P, Map<String, String>, R> initialize, String wanted,
                                Map<String, String> configuration) {
        return open(service, name, configurationKeys, initialize, wanted, configuration, null);
    }

    // with found null, the providers ServiceLoader finds
    static <P, R> R open(Class<P> service, Function<P, String> name, Function<P, Set<String>> configurationKeys,
                         BiFunction<P, Map<String, String>, R> initialize, String wanted,
                         Map<String, String> configuration, List<ServiceLoader.Provider<P>> found) {
        Objects.requireNonNull(wanted, "name");
        Map<String, String> copy = Map.copyOf(Objects.requireNonNull(configuration, "configuration"));
        if (wanted.isBlank()) {
            throw new IllegalArgumentException("name is blank");
        }
        List<Named<P>> providers = providers(service, name, found == null ? found(service) : found);
        List<Named<P>> named = providers.stream().filter(provider -> wanted.equals(provider.name())).toList();
        if (named.isEmpty()) {
            Set<String> names = new TreeSet<>();
            providers.forEach(provider -> names.add(provider.name()));
            throw new IllegalArgumentException("No provider named '" + wanted + "'; available: " + names);
        }
        if (named.size() > 1) {
            throw new ServiceConfigurationError("More than one provider of " + service.getName() + " is named '"
                    + wanted + "': " + named.stream().map(each -> each.provider().getClass().getName()).toList());
        }
        P provider = named.getFirst().provider();
        Set<String> missing = new LinkedHashSet<>(configurationKeys.apply(provider));
        missing.removeAll(copy.keySet());
        if (!missing.isEmpty()) {
            throw new IllegalArgumentException("Provider '" + wanted + "' is missing configuration: " + missing);
        }
        return initialize.apply(provider, copy);
    }

    private static <P> List<ServiceLoader.Provider<P>> found(Class<P> service) {
        return ServiceLoader.load(service).stream().toList();
    }

    // each provider made, with its name; the first that fails ends the choice, named by its class
    private static <P> List<Named<P>> providers(Class<P> service, Function<P, String> name,
                                                List<ServiceLoader.Provider<P>> found) {
        List<Named<P>> providers = new ArrayList<>();
        for (ServiceLoader.Provider<P> each : found) {
            P provider;
            String given;
            try {
                provider = each.get();
                given = name.apply(provider);
            } catch (ServiceConfigurationError | RuntimeException e) {
                Throwable failure = e instanceof ServiceConfigurationError && e.getCause() != null ? e.getCause() : e;
                throw new ServiceConfigurationError("The provider " + each.type().getName() + " of " + service.getName()
                        + " cannot be loaded: it failed with " + failure.getClass().getName(), e);
            }
            providers.add(new Named<>(Objects.requireNonNull(given,
                    () -> "The provider " + each.type().getName() + " of " + service.getName() + " gives no name"),
                    provider));
        }
        return providers;
    }

    private record Named<P>(String name, P provider) {
    }
}
