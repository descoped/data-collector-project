package io.descoped.dc.core.executor;

import io.descoped.dc.api.ConfigurationMap;
import io.descoped.dc.api.Termination;
import io.descoped.dc.api.content.ContentStore;
import io.descoped.dc.api.http.Client;
import io.descoped.dc.api.services.Services;
import io.descoped.dc.core.SpecificationSource;
import io.descoped.dc.core.el.CompiledTexts;
import io.descoped.dc.core.handler.ParallelHandler;
import io.descoped.dc.core.query.CompiledQueries;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The shell of a worker built from a model. On the engine that runs the model ({@code -Ddc.engine=model}) the builder
 * makes nothing that only today's engine uses: no thread pool, no tasks, no termination flag, no counters, no
 * reordering and no run value of the nodes; the services both engines use are there, and {@link Worker#context()}
 * gives them. The rest of the build is ModelWorkerBuildTest's.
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
}
