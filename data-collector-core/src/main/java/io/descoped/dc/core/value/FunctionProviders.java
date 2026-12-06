package io.descoped.dc.core.value;

import io.descoped.dc.api.function.FunctionProvider;
import io.descoped.dc.api.function.ValueFunction;
import io.descoped.dc.api.model.Template;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.ServiceConfigurationError;
import java.util.ServiceLoader;
import java.util.TreeMap;

/**
 * The functions deployments give specifications: the providers of {@link FunctionProvider}, loaded once with the
 * {@link ServiceLoader}, each function found by its provider's name and its own. A call is looked up among them only,
 * so a specification never names a class and nothing is called by reflection. Two providers of one name, and a name
 * of a provider or of a function that the text cannot write as a name, are refused: {@link #installed()} throws, with
 * an error that names it, every time it is asked, so no specification is checked or run with the providers in that
 * state.
 */
public final class FunctionProviders {

    private final Map<String, Map<String, ValueFunction>> byName;

    private FunctionProviders(Map<String, Map<String, ValueFunction>> byName) {
        this.byName = Collections.unmodifiableMap(byName);
    }

    // loaded once; a problem with the providers is kept and reported on every use
    private static final class Installed {
        private static final FunctionProviders PROVIDERS;
        private static final IllegalStateException FAILURE;

        static {
            FunctionProviders providers = null;
            IllegalStateException failure = null;
            try {
                List<FunctionProvider> found = new ArrayList<>();
                ServiceLoader.load(FunctionProvider.class, FunctionProviders.class.getClassLoader())
                        .forEach(found::add);
                providers = of(found);
            } catch (IllegalStateException e) {
                failure = e;
            } catch (ServiceConfigurationError e) {
                failure = new IllegalStateException("A function provider cannot be loaded: " + e.getMessage(), e);
            } catch (RuntimeException e) {
                failure = new IllegalStateException("A function provider cannot be loaded: it failed with "
                        + e.getClass().getName(), e);
            }
            PROVIDERS = providers;
            FAILURE = failure;
        }

        private Installed() {
        }
    }

    /**
     * The functions of the providers found with the {@link ServiceLoader}.
     *
     * @return the functions
     * @throws IllegalStateException if two providers give one name, or a provider gives a name that is not one or
     *                               fails to give its name or its functions
     */
    public static FunctionProviders installed() {
        if (Installed.FAILURE != null) {
            throw new IllegalStateException(Installed.FAILURE.getMessage(), Installed.FAILURE);
        }
        return Installed.PROVIDERS;
    }

    /**
     * The functions of the given providers.
     *
     * @param providers the providers
     * @return the functions
     * @throws IllegalStateException if two providers give one name, or a provider gives a name that is not one or
     *                               fails to give its name or its functions
     */
    public static FunctionProviders of(List<FunctionProvider> providers) {
        Map<String, Map<String, ValueFunction>> byName = new TreeMap<>();
        for (FunctionProvider provider : providers) {
            String name;
            Map<String, ValueFunction> functions;
            try {
                name = provider.name();
                functions = provider.functions();
            } catch (RuntimeException e) {
                // the provider's message is not shown: the class of the failure says what went wrong
                throw new IllegalStateException("A function provider cannot be read: "
                        + provider.getClass().getName() + " failed with " + e.getClass().getName(), e);
            }
            if (!Template.isName(name)) {
                throw new IllegalStateException("A function provider's name is not a name: "
                        + provider.getClass().getName() + " gives " + (name == null ? "none" : "'" + name + "'"));
            }
            if (byName.containsKey(name)) {
                throw new IllegalStateException("Two function providers give the name '" + name + "'");
            }
            Map<String, ValueFunction> copy = new LinkedHashMap<>();
            (functions == null ? Map.<String, ValueFunction>of() : functions).forEach((function, code) -> {
                if (!Template.isName(function) || code == null) {
                    throw new IllegalStateException("The function provider '" + name + "' gives a function whose"
                            + " name is not a name, or no function: " + (function == null ? "none" : "'" + function
                            + "'"));
                }
                copy.put(function, code);
            });
            byName.put(name, Collections.unmodifiableMap(copy));
        }
        return new FunctionProviders(byName);
    }

    /**
     * A function, by the name of its provider and its own.
     *
     * @param provider the name of the provider
     * @param function the name of the function
     * @return the function, or {@code null} when no provider of that name has it
     */
    public ValueFunction find(String provider, String function) {
        Map<String, ValueFunction> functions = byName.get(provider);
        return functions == null ? null : functions.get(function);
    }

    /**
     * Whether a provider of the name is installed.
     *
     * @param provider the name
     * @return {@code true} when one is
     */
    public boolean hasProvider(String provider) {
        return byName.containsKey(provider);
    }

    /**
     * The names of the providers, sorted.
     *
     * @return the names
     */
    public List<String> providers() {
        return List.copyOf(byName.keySet());
    }

    /**
     * The names of the functions of a provider, in the order it gave them.
     *
     * @param provider the name of the provider
     * @return the names; empty when there is no such provider
     */
    public List<String> functions(String provider) {
        return List.copyOf(byName.getOrDefault(provider, Map.of()).keySet());
    }
}
