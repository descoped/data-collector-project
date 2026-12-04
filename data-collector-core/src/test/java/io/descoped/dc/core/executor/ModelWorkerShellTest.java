package io.descoped.dc.core.executor;

import io.descoped.dc.api.ConfigurationMap;
import io.descoped.dc.api.Termination;
import io.descoped.dc.api.content.ContentStore;
import io.descoped.dc.api.http.Client;
import io.descoped.dc.api.model.Specification;
import io.descoped.dc.api.services.Services;
import io.descoped.dc.core.SpecificationSource;
import io.descoped.dc.core.el.CompiledTexts;
import io.descoped.dc.core.handler.ParallelHandler;
import io.descoped.dc.core.query.CompiledQueries;
import io.descoped.dc.dsl.model.SpecificationReader;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The shell of a worker built from a model. On the engine that runs the model ({@code -Ddc.engine=model}) the builder
 * makes nothing that only today's engine uses: no thread pool, no tasks, no termination flag, no counters, no
 * reordering and no run value of the nodes; the services both engines use are there, and {@link Worker#context()}
 * gives them. The refusals of {@code build()} are the same on both engines.
 */
class ModelWorkerShellTest {

    private static final List<Class<?>> TODAYS_ENGINE = List.of(FixedThreadPool.class, WorkerTasks.class,
            Termination.class, ParallelHandler.Counters.class, BufferedReordering.class, SpecificationRun.class);
    private static final List<Class<?>> BOTH_ENGINES = List.of(ConfigurationMap.class, Client.class,
            ContentStore.class, CommittedPositions.class, CompiledTexts.class, CompiledQueries.class,
            ProcessorRegistry.class);

    @Test
    void aWorkerOfAModelHasTheServicesOfItsEngine() {
        Worker worker = Worker.newBuilder()
                .specification(SpecificationSource.model(SpecificationSource.PAGE_TEST))
                .configuration(Map.of("content.stream.connector", "discarding"))
                .build();
        Services services = worker.context().services();

        BOTH_ENGINES.forEach(type -> assertTrue(services.contains(type), type::getName));
        boolean onTheModel = EngineSwitch.runsTheModel();
        TODAYS_ENGINE.forEach(type -> assertEquals(!onTheModel, services.contains(type), type::getName));
        assertEquals("topic", worker.topic());
        assertEquals("TEST", worker.getSpecificationId());
    }

    @Test
    void aProcessorNoProviderGivesIsRefusedWithTheSameMessage() {
        Specification model = SpecificationReader.read("process.dc", """
                specification processing "an unknown processor" {
                  topic "processing"

                  get list "http://localhost/list" {
                    call other()
                    process "com.example.First"
                  }

                  get other "http://localhost/other" {
                    process "com.example.Second" yields value
                  }
                }
                """).specification();

        UnresolvedNameException refused = assertThrows(UnresolvedNameException.class,
                () -> Worker.newBuilder().specification(model).build());

        assertEquals(UnresolvedNameException.UNKNOWN_PROCESSOR, refused.code());
        // the walk from the start function reaches the called function's process first
        assertTrue(refused.getMessage().contains("com.example.Second"), refused.getMessage());
        assertFalse(refused.getMessage().contains("com.example.First"), refused.getMessage());
    }

    @Test
    void aWorkerThreadsSettingBelowOneIsRefusedAsTodaysPoolRefusesIt() {
        Worker.WorkerBuilder builder = Worker.newBuilder()
                .specification(SpecificationSource.model(SpecificationSource.PAGE_TEST))
                .configuration(Map.of("data.collector.worker.threads", "0"));

        assertThrows(IllegalArgumentException.class, builder::build);
    }

    // a model always has a security configuration on today's engine, with or without a certificate, so a certificate
    // source without a bundle name is no refusal for a model: the worker has a client without a certificate
    @Test
    void aModelThatNamesNoCertificateIsBuiltWithACertificateSourceAndNoBundleName(@TempDir Path certificates) {
        Worker worker = Worker.newBuilder()
                .specification(SpecificationSource.model(SpecificationSource.PAGE_TEST))
                .buildCertificateFactory(certificates)
                .build();

        assertTrue(worker.context().services().contains(Client.class));
        assertEquals("topic", worker.topic());
    }
}
