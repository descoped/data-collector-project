package io.descoped.dc.core.executor;

import io.descoped.dc.api.Processor;
import io.descoped.dc.api.Specification;
import io.descoped.dc.api.context.ExecutionContext;
import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;

import static io.descoped.dc.api.Builders.execute;
import static io.descoped.dc.api.Builders.forEach;
import static io.descoped.dc.api.Builders.get;
import static io.descoped.dc.api.Builders.jqpath;
import static io.descoped.dc.api.Builders.process;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A run finds a processor by the name its {@code Process} node gives: a provider's name, or the qualified name of a
 * class registered on the worker. The tests of this module cannot provide a service, so the provider's lookup is
 * given to the registry here; {@code ProvidersTest} (data-collector-testutils) finds a real provider.
 */
class ProcessorRegistryTest {

    static final String URL = "http://localhost/";

    @Test
    void thatAProcessorIsFoundByItsProvidersName() {
        ProcessorRegistry registry = ProcessorRegistry.resolve(Set.of("provided"), Set.of(),
                name -> "provided".equals(name) ? Optional.of(Provided.class) : Optional.empty());
        assertEquals(Provided.class, registry.processorClass("provided"));
    }

    @Test
    void thatAProcessorIsFoundByTheNameOfItsRegisteredClass() {
        ProcessorRegistry registry = ProcessorRegistry.resolve(Set.of(Registered.class.getName()), Set.of(Registered.class));
        assertEquals(Registered.class, registry.processorClass(Registered.class.getName()));
    }

    @Test
    void thatANameOfAProviderAndOfAnotherRegisteredClassIsRefused() {
        Set<String> names = Set.of(Registered.class.getName());
        Set<Class<? extends Processor>> registered = Set.of(Registered.class);
        Function<String, Optional<Class<? extends Processor>>> providers = name -> Optional.of(Provided.class);
        assertThrows(IllegalStateException.class, () -> ProcessorRegistry.resolve(names, registered, providers));
    }

    @Test
    void thatANameTheRunDidNotResolveIsRefused() {
        ProcessorRegistry registry = ProcessorRegistry.resolve(Set.of(), Set.of(Registered.class));
        String name = Registered.class.getName();
        assertThrows(IllegalStateException.class, () -> registry.processorClass(name));
    }

    // the worker resolves the processors of every Process its start function reaches, also through a ForEach and an
    // Execute, once, when it is built
    @Test
    void thatTheWorkerResolvesTheClassesRegisteredOnIt() {
        Worker worker = Worker.newBuilder()
                .specification(specification())
                .processor(Registered.class)
                .build();
        ProcessorRegistry registry = worker.context().services().get(ProcessorRegistry.class);
        assertEquals(Registered.class, registry.processorClass(Registered.class.getName()));
    }

    @Test
    void thatTheWorkerRefusesAClassNobodyRegistered() {
        Worker.WorkerBuilder builder = Worker.newBuilder().specification(specification());
        IllegalStateException refused = assertThrows(IllegalStateException.class, builder::build);
        assertTrue(refused.getMessage().contains(Registered.class.getName()), refused.getMessage());
        assertTrue(refused.getMessage().contains("WorkerBuilder.processor(Class)"), refused.getMessage());
    }

    static Specification specification() {
        return Specification.start("processors", "processors", "start")
                .function(get("start").url(URL)
                        .pipe(forEach(jqpath(".[]"))
                                .pipe(execute("item"))))
                .function(get("item").url(URL)
                        .pipe(process(Registered.class)))
                .end();
    }

    public static class Registered implements Processor {
        @Override
        public ExecutionContext process(ExecutionContext input) {
            return ExecutionContext.empty();
        }

        @Override
        public Map<String, Object> process(Input input) {
            return Map.of();
        }
    }

    public static class Provided implements Processor {
        @Override
        public ExecutionContext process(ExecutionContext input) {
            return ExecutionContext.empty();
        }

        @Override
        public Map<String, Object> process(Input input) {
            return Map.of();
        }
    }
}
