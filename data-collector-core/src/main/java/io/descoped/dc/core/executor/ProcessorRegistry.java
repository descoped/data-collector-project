package io.descoped.dc.core.executor;

import io.descoped.dc.api.Processor;
import io.descoped.dc.api.ProcessorProvider;

import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Function;

/**
 * The processors a run executes, by the name a {@code process} step gives. A name is the name of a
 * {@link ProcessorProvider}, found with {@link java.util.ServiceLoader} ({@link ProcessorProvider#find(String)}), or
 * the qualified name of a class registered on the worker ({@link Worker.WorkerBuilder#processor(Class)}). The names
 * are resolved once, when the worker is built; a name is never turned into a class by loading it.
 * <p>
 * The worker registers the registry in its services, and makes a new processor of the registry for each
 * {@code process} step that runs.
 */
public final class ProcessorRegistry {

    private final Map<String, Class<? extends Processor>> classByName;

    private ProcessorRegistry(Map<String, Class<? extends Processor>> classByName) {
        this.classByName = classByName;
    }

    /**
     * Resolves the names a run's {@code process} steps give.
     *
     * @param names      the names to resolve
     * @param registered the classes registered on the worker, each under its qualified name
     * @return the registry
     * @throws UnresolvedNameException if a name is neither a provider's nor a registered class's
     * @throws IllegalStateException   if a name names more than one processor
     */
    public static ProcessorRegistry resolve(Collection<String> names, Collection<Class<? extends Processor>> registered) {
        return resolve(names, registered, ProcessorProvider::find);
    }

    // providers: the class of the provider with a name. A test gives its own, because a service that the tests of a
    // named module provide is not found by the ServiceLoader
    static ProcessorRegistry resolve(Collection<String> names, Collection<Class<? extends Processor>> registered,
                                     Function<String, Optional<Class<? extends Processor>>> providers) {
        Objects.requireNonNull(names, "names");
        Objects.requireNonNull(registered, "registered");
        Map<String, Class<? extends Processor>> registeredByName = new LinkedHashMap<>();
        for (Class<? extends Processor> processorClass : registered) {
            registeredByName.put(processorClass.getName(), processorClass);
        }
        Map<String, Class<? extends Processor>> classByName = new LinkedHashMap<>();
        for (String name : names) {
            Class<? extends Processor> provided = providers.apply(name).orElse(null);
            Class<? extends Processor> registeredClass = registeredByName.get(name);
            if (provided != null && registeredClass != null && !provided.equals(registeredClass)) {
                throw new IllegalStateException("More than one processor is named: " + name);
            }
            Class<? extends Processor> processorClass = provided != null ? provided : registeredClass;
            if (processorClass == null) {
                throw new UnresolvedNameException(UnresolvedNameException.UNKNOWN_PROCESSOR, unknown(name));
            }
            classByName.put(name, processorClass);
        }
        return new ProcessorRegistry(Map.copyOf(classByName));
    }

    /**
     * The class of the processor with a name.
     *
     * @param name the name a {@code process} step gives
     * @return the class
     * @throws IllegalStateException if the run has no processor of that name
     */
    public Class<? extends Processor> processorClass(String name) {
        Class<? extends Processor> processorClass = classByName.get(name);
        if (processorClass == null) {
            throw new IllegalStateException(unknown(name));
        }
        return processorClass;
    }

    private static String unknown(String name) {
        return "No processor is named '" + name + "': provide a ProcessorProvider of that name, or register the class on"
                + " the worker with WorkerBuilder.processor(Class)";
    }
}
