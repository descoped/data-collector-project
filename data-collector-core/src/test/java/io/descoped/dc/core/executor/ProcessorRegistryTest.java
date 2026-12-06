package io.descoped.dc.core.executor;

import io.descoped.dc.api.Processor;
import io.descoped.dc.api.model.Specification;
import io.descoped.dc.core.TestProcessors.Provided;
import io.descoped.dc.core.TestProcessors.Registered;
import io.descoped.dc.core.TextModels;
import org.junit.jupiter.api.Test;

import java.util.Optional;
import java.util.Set;
import java.util.function.Function;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A run finds a processor by the name its {@code process} step gives: a provider's name, or the qualified name of a
 * class registered on the worker. The tests of this module cannot provide a service, so the provider's lookup is
 * given to the registry here; {@code ProvidersTest} (data-collector-testutils) finds a real provider.
 */
class ProcessorRegistryTest {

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

    // the worker resolves the processors of every process step its start function reaches, also through an each and a
    // call, once, when it is built
    @Test
    void thatTheWorkerResolvesTheClassesRegisteredOnIt() {
        Worker worker = Worker.newBuilder()
                .specification(specification())
                .processor(Registered.class)
                .build();
        ProcessorRegistry registry = worker.services().get(ProcessorRegistry.class);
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
        return TextModels.read("""
                specification processors "processors" {
                  uses api 1, jq 1
                  topic "processors"

                  get start "http://localhost/" {
                    each jq '.[]' {
                      call item()
                    }
                  }

                  get item "http://localhost/" {
                    process "io.descoped.dc.core.TestProcessors$Registered"
                  }
                }
                """);
    }
}
