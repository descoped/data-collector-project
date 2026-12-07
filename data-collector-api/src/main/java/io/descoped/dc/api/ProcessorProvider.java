package io.descoped.dc.api;

import io.descoped.dc.api.internal.Providers;

import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.ServiceLoader;

/**
 * A {@link Processor} registered under a name, so that a specification can run it: a {@code process} step names the
 * provider ({@code process "<name>"} in the text), never a class, and no class is loaded by a name from a
 * specification.
 *
 * <p>A provider is a service: it is registered with {@code provides} in its {@code module-info.java} and in
 * {@code META-INF/services}, and it has a public constructor without parameters. A new processor is created each time a
 * {@code process} step runs, by dc: the processor's class is public, and its package exported or open to dc.
 */
public interface ProcessorProvider {

    /**
     * The name a specification uses.
     *
     * @return the name
     */
    String name();

    /**
     * The processor the name stands for.
     *
     * @return the processor's class
     */
    Class<? extends Processor> processorClass();

    /**
     * The processor registered under a name.
     *
     * @param name the name
     * @return the processor's class, or empty when no provider has the name
     * @throws IllegalStateException if more than one provider has the name, so that a second jar cannot replace a
     *                               processor unnoticed
     */
    static Optional<Class<? extends Processor>> find(String name) {
        Objects.requireNonNull(name, "name");
        List<Class<? extends Processor>> named = Providers.of(ProcessorProvider.class).stream()
                .map(ServiceLoader.Provider::get)
                .filter(provider -> name.equals(provider.name()))
                .<Class<? extends Processor>>map(ProcessorProvider::processorClass)
                .toList();
        if (named.size() > 1) {
            throw new IllegalStateException("More than one ProcessorProvider is named: " + name);
        }
        return named.stream().findFirst();
    }

    /**
     * The name a processor is registered under.
     *
     * @param processorClass the processor's class
     * @return the name, or empty when no provider has the class
     */
    static Optional<String> nameOf(Class<? extends Processor> processorClass) {
        Objects.requireNonNull(processorClass, "processorClass");
        return Providers.of(ProcessorProvider.class).stream()
                .map(ServiceLoader.Provider::get)
                .filter(provider -> processorClass.equals(provider.processorClass()))
                .map(ProcessorProvider::name)
                .findFirst();
    }
}
