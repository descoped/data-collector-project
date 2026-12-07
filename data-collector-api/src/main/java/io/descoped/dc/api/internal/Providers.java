package io.descoped.dc.api.internal;

import java.util.ArrayList;
import java.util.List;
import java.util.ServiceLoader;
import java.util.concurrent.atomic.AtomicReference;

/**
 * The one place dc finds the providers of a service of the plug-in API: its own (the named modules of the boot layer
 * and the class path), and those of the plug-ins an operator installed, each in a module layer of its own. This module
 * declares {@code uses} for every service dc loads. Only dc's own modules read this package.
 */
public final class Providers {

    // null until the plug-ins are installed or dc first looks a provider up, which fixes that there are none
    private static final AtomicReference<List<ModuleLayer>> PLUG_INS = new AtomicReference<>();

    private Providers() {
    }

    /**
     * The providers of a service, dc's own and then each plug-in's, in the order the plug-ins were installed.
     *
     * @param service the service
     * @param <S>     the service's type
     * @return the providers, none of them made
     * @throws java.util.ServiceConfigurationError if a provider cannot be located
     */
    public static <S> List<ServiceLoader.Provider<S>> of(Class<S> service) {
        List<ServiceLoader.Provider<S>> found = new ArrayList<>(own(service));
        PLUG_INS.compareAndSet(null, List.of());
        for (ModuleLayer layer : PLUG_INS.get()) {
            found.addAll(of(layer, service));
        }
        return found;
    }

    /**
     * dc's own providers of a service, without those of a plug-in.
     *
     * @param service the service
     * @param <S>     the service's type
     * @return the providers, none of them made
     * @throws java.util.ServiceConfigurationError if a provider cannot be located
     */
    public static <S> List<ServiceLoader.Provider<S>> own(Class<S> service) {
        return ServiceLoader.load(service, Providers.class.getClassLoader()).stream().toList();
    }

    /**
     * The providers of a service that the modules of a layer give, without those of its parents.
     *
     * @param layer   the layer of a plug-in
     * @param service the service
     * @param <S>     the service's type
     * @return the providers, none of them made
     * @throws java.util.ServiceConfigurationError if a provider cannot be located
     */
    public static <S> List<ServiceLoader.Provider<S>> of(ModuleLayer layer, Class<S> service) {
        // a loader over a layer gives the providers of its parents too, which are dc's own
        return ServiceLoader.load(layer, service).stream()
                .filter(provider -> provider.type().getModule().getLayer() == layer)
                .toList();
    }

    /**
     * Installs the layers of the plug-ins, once, before dc looks any provider up: what is looked up is kept, so a
     * plug-in installed later would be missing from a part of dc.
     *
     * @param layers the layer of each plug-in
     * @throws IllegalStateException if plug-ins are installed already, or dc has looked a provider up
     */
    public static void install(List<ModuleLayer> layers) {
        if (!PLUG_INS.compareAndSet(null, List.copyOf(layers))) {
            throw new IllegalStateException("The plug-ins are installed once, before dc looks any provider up");
        }
    }
}
