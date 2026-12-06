package io.descoped.dc.api.function;

import java.util.Map;

/**
 * Functions a deployment gives specifications under a name: a specification calls one as
 * {@code provider.function(argument, ...)}, as a value or in a text as {@code ${provider.function(...)}}. This is how a
 * specification reaches code of a deployment's own, for example to sign a request for a service with a security
 * scheme of its own. dc calls only the functions a provider gives, by their names; it loads no class by a name of a
 * specification and calls nothing by reflection.
 *
 * <p>A provider is a service: it is registered with {@code provides} in its {@code module-info.java} and in
 * {@code META-INF/services}, and it has a public constructor without parameters. The providers are loaded once, and
 * their functions are shared by every worker, so a function must be thread-safe. A provider's name and the names of
 * its functions are names of the text language: an ASCII letter or {@code _}, then ASCII letters, digits, {@code _}
 * and {@code -}. Two providers of one name, or a name that is not a name, stop the worker from being built, with an
 * error that names it.
 */
public interface FunctionProvider {

    /**
     * The name a specification calls the functions by.
     *
     * @return the name
     */
    String name();

    /**
     * The functions, by their names.
     *
     * @return the functions
     */
    Map<String, ValueFunction> functions();
}
