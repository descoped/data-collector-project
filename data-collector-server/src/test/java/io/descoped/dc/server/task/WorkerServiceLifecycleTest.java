package io.descoped.dc.server.task;

import io.descoped.dc.api.model.Specification;
import io.descoped.dc.application.health.HealthApplicationMonitor;
import io.descoped.dc.application.health.HealthApplicationResource;
import io.descoped.dc.application.health.HealthConfigResource;
import io.descoped.dc.application.health.HealthResourceFactory;
import io.descoped.dc.server.SpecificationTexts;
import io.descoped.dc.server.content.ContentStoreComponent;
import io.descoped.dc.test.server.TestServer;
import io.descoped.dc.test.server.TestServerExtension;
import io.descoped.dc.test.server.TestServerFactory;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Predicate;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;

@ExtendWith(TestServerExtension.class)
class WorkerServiceLifecycleTest {

    static final Logger LOG = LoggerFactory.getLogger(WorkerServiceLifecycleTest.class);

    static final Predicate<Task> isSpecificationRunning = task -> task.workerService.list().stream().anyMatch(job -> task.specification.id().equals(job.specificationId));

    static final Map<WorkerLifecycleCallback.Kind, AtomicInteger> lifecycleCounter = new ConcurrentHashMap<>();

    static Specification createSpecification(TestServer testServer, String listQueryString, String eventQueryString) {
        return SpecificationTexts.read(SpecificationTexts.eventFeed(testServer.testURL(""), listQueryString, eventQueryString));
    }

    static Stream<Task> specificationProvider() {
        TestServer testServer = TestServerFactory.instance().currentServer();

        HealthResourceFactory healthResourceFactory = HealthResourceFactory.create();
        healthResourceFactory.getHealthResource(HealthConfigResource.class).setConfiguration(testServer.getConfiguration().asMap());
        HealthApplicationMonitor applicationMonitor = healthResourceFactory.getHealthResource(HealthApplicationResource.class).getMonitor();
        applicationMonitor.setServerStatus(HealthApplicationMonitor.ServerStatus.RUNNING);

        WorkerService workerService = new WorkerService(testServer.getConfiguration(),healthResourceFactory,
                null, ContentStoreComponent.create(testServer.getConfiguration()), false, WorkerServiceLifecycleTest::workerLifecycleCallback);

        if (false) {
            return Stream.of(new Task(workerService, createSpecification(testServer, "&stopAt=1000", "?failWithStatusCode=404&failAt=1105"), true));
        }

        return Stream.of(
                new Task(workerService, createSpecification(testServer, "&stopAt=1000", ""), false)
                , new Task(workerService, createSpecification(testServer, "&stopAt=1000", ""), false)
                , new Task(workerService, createSpecification(testServer, "&stopAt=1000", "?failWithStatusCode=404&failAt=1105"), true)
                , new Task(workerService, createSpecification(testServer, "&stopAt=1000", ""), true)
                , new Task(workerService, createSpecification(testServer, "&stopAt=1000", ""), true)
                , new Task(workerService, createSpecification(testServer, "&stopAt=1000", "?failWithStatusCode=404&failAt=1105"), true)
                , new Task(workerService, createSpecification(testServer, "&stopAt=1000", ""), true)
                , new Task(workerService, createSpecification(testServer, "&stopAt=1000", ""), true)
                , new Task(workerService, createSpecification(testServer, "&stopAt=1000", ""), true)
                , new Task(workerService, createSpecification(testServer, "&stopAt=1000", ""), true)
                , new Task(workerService, createSpecification(testServer, "&stopAt=1000", "?failWithStatusCode=404&failAt=1105"), true) // hangs here
                , new Task(workerService, createSpecification(testServer, "&stopAt=1000", ""), true)
                , new Task(workerService, createSpecification(testServer, "&stopAt=1000", ""), true)
                , new Task(workerService, createSpecification(testServer, "&stopAt=1000", ""), true)
                , new Task(workerService, createSpecification(testServer, "&stopAt=1000", "?failWithStatusCode=404&failAt=1105"), true)
                , new Task(workerService, createSpecification(testServer, "&stopAt=1000", ""), true)
                , new Task(workerService, createSpecification(testServer, "&stopAt=1000", ""), true)
                , new Task(workerService, createSpecification(testServer, "&stopAt=1000", ""), true)
                , new Task(workerService, createSpecification(testServer, "&stopAt=1000", "?failWithStatusCode=404&failAt=1105"), true)
                , new Task(workerService, createSpecification(testServer, "&stopAt=1000", ""), true)
                , new Task(workerService, createSpecification(testServer, "&stopAt=1000", ""), true)
                , new Task(workerService, createSpecification(testServer, "&stopAt=1000", ""), true)
                , new Task(workerService, createSpecification(testServer, "&stopAt=1000", "?failWithStatusCode=404&failAt=1105"), true)
                , new Task(workerService, createSpecification(testServer, "&stopAt=1000", ""), true)
                , new Task(workerService, createSpecification(testServer, "&stopAt=1000", ""), true)
                , new Task(workerService, createSpecification(testServer, "&stopAt=1000", ""), true)
                , new Task(workerService, createSpecification(testServer, "&stopAt=1000", ""), true)
                , new Task(workerService, createSpecification(testServer, "&stopAt=1000", "?failWithStatusCode=404&failAt=1105"), true)
                , new Task(workerService, createSpecification(testServer, "&stopAt=1000", ""), true)
                , new Task(workerService, createSpecification(testServer, "&stopAt=1000", ""), true)
                , new Task(workerService, createSpecification(testServer, "&stopAt=1000", ""), true)
                , new Task(workerService, createSpecification(testServer, "&stopAt=1000", ""), true)
                , new Task(workerService, createSpecification(testServer, "&stopAt=1000", "?failWithStatusCode=404&failAt=1105"), true)
                , new Task(workerService, createSpecification(testServer, "&stopAt=1000", ""), true)
                , new Task(workerService, createSpecification(testServer, "&stopAt=1000", ""), true)
                , new Task(workerService, createSpecification(testServer, "&stopAt=1000", ""), true)
                , new Task(workerService, createSpecification(testServer, "&stopAt=1000", ""), true)
                , new Task(workerService, createSpecification(testServer, "&stopAt=1000", "?failWithStatusCode=404&failAt=1105"), true)
                , new Task(workerService, createSpecification(testServer, "&stopAt=1000", ""), true)
                , new Task(workerService, createSpecification(testServer, "&stopAt=1000", ""), true)
                , new Task(workerService, createSpecification(testServer, "&stopAt=1000", ""), true)
                , new Task(workerService, createSpecification(testServer, "&stopAt=1000", ""), true)
                , new Task(workerService, createSpecification(testServer, "&stopAt=1000", "?failWithStatusCode=404&failAt=1105"), true)
                , new Task(workerService, createSpecification(testServer, "&stopAt=1000", ""), true)
                , new Task(workerService, createSpecification(testServer, "&stopAt=1000", ""), true)
                , new Task(workerService, createSpecification(testServer, "&stopAt=1000", ""), true)
                , new Task(workerService, createSpecification(testServer, "&stopAt=1000", ""), true)
        );
    }

    static void workerLifecycleCallback(WorkerLifecycleCallback workerLifecycleCallback) {
        LOG.trace("[{}] - workerId: {} - specId: {} - workerListSize: {} - status: {}",
                workerLifecycleCallback.kind,
                workerLifecycleCallback.workerObservable.workerId(),
                workerLifecycleCallback.workerObservable.specificationId(),
                workerLifecycleCallback.workManager.list().size(),
                workerLifecycleCallback.workerStatus
        );

        lifecycleCounter.get(workerLifecycleCallback.kind).incrementAndGet();
    }

    @BeforeAll
    static void beforeAll() {
        List.of(WorkerLifecycleCallback.Kind.values()).forEach(key -> lifecycleCounter.computeIfAbsent(key, counter -> new AtomicInteger()));
    }

    @AfterAll
    static void afterAll() {
        Map.Entry<WorkerLifecycleCallback.Kind, AtomicInteger> lastCounter = null;
        for (Map.Entry<WorkerLifecycleCallback.Kind, AtomicInteger> counter : lifecycleCounter.entrySet()) {
            if (lastCounter == null) {
                lastCounter = counter;
                continue;
            }
            assertEquals(lastCounter.getValue().get(), counter.getValue().get(), counter.getKey().name());
        }
    }

    @ParameterizedTest
    @MethodSource("specificationProvider")
    void testSpecificationWorkerLifecycle(Task task) throws InterruptedException {
        task.workerService.createOrRejectTask(task.specification, TaskSettings.DEFAULTS);

        int n = 0;
        if (task.waitForCompletion) {
            while (isSpecificationRunning.test(task)) {
                if (n > 25) {
                    throw new RuntimeException("WorkerObserver.finish was not called! The worker has not been completed.");
                }
                TimeUnit.MILLISECONDS.sleep(250);
                LOG.trace("{}: Running... ON_START_BEFORE_TRY_LOCK: {}, ON_FINISH_AFTER_UNLOCK: {}", task.index,
                        lifecycleCounter.get(WorkerLifecycleCallback.Kind.ON_START_BEFORE_TRY_LOCK).get(),
                        lifecycleCounter.get(WorkerLifecycleCallback.Kind.ON_FINISH_AFTER_UNLOCK).get()
                );
                n++;
            }

            LOG.trace("Done");
        }
    }

    static class Task {
        static final AtomicInteger count = new AtomicInteger(0);
        final WorkerService workerService;
        final Specification specification;
        final boolean waitForCompletion;
        final int index;

        Task(WorkerService workerService, Specification specification, boolean waitForCompletion) {
            this.workerService = workerService;
            this.specification = specification;
            this.waitForCompletion = waitForCompletion;
            this.index = count.incrementAndGet();
        }
    }


}
