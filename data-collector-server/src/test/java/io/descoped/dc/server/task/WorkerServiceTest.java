package io.descoped.dc.server.task;

import io.descoped.config.DynamicConfiguration;
import io.descoped.dc.api.model.Specification;
import io.descoped.dc.api.plan.Diagnostic;
import io.descoped.dc.application.health.HealthResourceFactory;
import io.descoped.dc.server.SpecificationTexts;
import io.descoped.dc.server.content.ContentStoreComponent;
import io.descoped.dc.server.specification.RefusedSpecificationException;
import io.descoped.dc.test.client.TestClient;
import io.descoped.dc.test.server.TestServer;
import io.descoped.dc.test.server.TestServerExtension;
import io.descoped.dc.test.source.EventFeed;
import io.descoped.dc.testkit.simulator.SourceHost;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import javax.inject.Inject;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

@ExtendWith(TestServerExtension.class)
class WorkerServiceTest {

    // the event feed of the test server, with what the URL of an event document adds to its query
    static Specification specification(String baseURL, String eventQuery) {
        return SpecificationTexts.read(SpecificationTexts.eventFeed(baseURL, "", "?type=event" + eventQuery));
    }

    @Inject
    TestClient client;

    @Inject
    TestServer testServer;

    final SourceHost feed = EventFeed.serve();

    @AfterEach
    void stopTheFeed() {
        feed.close();
    }

    @Test
    void testWorkerService() throws InterruptedException {
        WorkerService workerService = new WorkerService(testServer.getConfiguration(),
                HealthResourceFactory.create(),
                null,
                ContentStoreComponent.create(testServer.getConfiguration()));

        Specification specification = specification(EventFeed.root(feed), "");
        String workerId = workerService.createOrRejectTask(specification, TaskSettings.DEFAULTS);
        assertNull(workerService.createOrRejectTask(specification, TaskSettings.DEFAULTS),
                "a running task writes to the topic");

        Thread.sleep(500);
        workerService.cancelTask(workerId);

        Thread.sleep(2000);
        assertTrue(workerService.list().isEmpty(), "Task list should be empty!");
    }

    @Test
    void testWorkerServiceWithFailAt() throws InterruptedException {
        WorkerService workerService = new WorkerService(testServer.getConfiguration(),
                HealthResourceFactory.create(),
                null,
                ContentStoreComponent.create(testServer.getConfiguration()));

        Specification specification = specification(EventFeed.root(feed), "&failWithStatusCode=404&failAt=1005");
        try {
            workerService.createOrRejectTask(specification, TaskSettings.DEFAULTS);

            Thread.sleep(3000);
        } finally {
            assertTrue(workerService.list().isEmpty(), "Task list should be empty!");
        }
    }

    // a task on a topic a running one writes to is refused before anything of its worker is built: the second
    // specification names a certificate bundle this server does not have, which building its worker would refuse, and
    // it is answered as a topic that is written (409), not as a bundle that is not found
    @Test
    void thatATaskOnAWrittenTopicBuildsNothing() throws InterruptedException {
        WorkerService workerService = new WorkerService(testServer.getConfiguration(),
                HealthResourceFactory.create(),
                null,
                ContentStoreComponent.create(testServer.getConfiguration()));
        Specification specification = specification(EventFeed.root(feed), "");
        Specification namesABundle = SpecificationTexts.read(SpecificationTexts.eventFeed(EventFeed.root(feed), "",
                "?type=event").replace("    header origin = \"http://localhost\"\n",
                "    header origin = \"http://localhost\"\n    certificate \"a-bundle\"\n"));
        assertEquals("a-bundle", namesABundle.certificate());

        String workerId = workerService.createOrRejectTask(specification, TaskSettings.DEFAULTS);
        try {
            assertNull(workerService.createOrRejectTask(namesABundle, TaskSettings.DEFAULTS),
                    "a running task writes to the topic");
        } finally {
            workerService.cancelTask(workerId);
        }
        Thread.sleep(2000);
        assertTrue(workerService.list().isEmpty(), "Task list should be empty!");
    }

    @Test
    void testServiceAlive() {
        client.get("/health/alive").expect200Ok();
    }

    @Test
    void testServiceReady() {
        client.get("/health/ready").expect200Ok();
    }

    // S8: the server scans for certificate bundles only in the directory it is given. Before, a server without one
    // walked its whole working directory for every task. A specification that names a bundle is refused then
    @Test
    void thatAServerWithoutACertificateDirectoryRefusesASpecificationThatNamesABundle() {
        assertTrue(testServer.getConfiguration().find("data.collector.certs.directory").isEmpty(), "the test server has no certificate directory");
        WorkerService workerService = new WorkerService(testServer.getConfiguration(),
                HealthResourceFactory.create(),
                null,
                ContentStoreComponent.create(testServer.getConfiguration()));
        Specification specification = SpecificationTexts.read("""
                specification S8 "names a bundle" {
                  uses api 1, jq 1, xpath 1, regex 1
                  topic "s8"
                  source "%s" {
                    certificate "a-bundle"
                  }

                  get list "%s" {
                  }
                }
                """.formatted(EventFeed.root(feed), EventFeed.url(feed, "/api/events?position=1&pageSize=1")));

        RefusedSpecificationException refused = assertThrows(RefusedSpecificationException.class, () -> workerService.createOrRejectTask(specification, TaskSettings.DEFAULTS));

        Diagnostic diagnostic = refused.diagnostics().getFirst();
        assertEquals("security.unknown-bundle", diagnostic.code());
        assertTrue(diagnostic.message().contains("a-bundle") && diagnostic.message().contains("data.collector.certs.directory"), diagnostic.message());
        assertTrue(workerService.list().isEmpty());
    }

    // the defaults of a task are checked when the service is made, when the server starts: a wrong one fails then,
    // with a message that names the key, never the value
    @Test
    void thatAWrongTaskDefaultFailsTheServiceWhenItIsMade() {
        DynamicConfiguration configuration = DynamicConfiguration.builder()
                .values(testServer.getConfiguration().asMap())
                .value("data.collector.task.read-ahead", "ahead-4711")
                .build();

        HealthResourceFactory health = HealthResourceFactory.create();
        ContentStoreComponent contentStore = ContentStoreComponent.create(configuration);
        IllegalArgumentException refused = assertThrows(IllegalArgumentException.class,
                () -> new WorkerService(configuration, health, null, contentStore));

        assertEquals("The configuration key data.collector.task.read-ahead takes a whole number from 0",
                refused.getMessage());
    }

    // the contact and the languages of dc's requests are checked when the service is made, when the server starts: a
    // wrong one fails then, with a message that names the key, never the value
    @Test
    void thatAWrongContactOrListOfLanguagesFailsTheServiceWhenItIsMade() {
        HealthResourceFactory health = HealthResourceFactory.create();
        for (String key : List.of("data.collector.http.contact", "data.collector.http.accept-language")) {
            DynamicConfiguration configuration = DynamicConfiguration.builder()
                    .values(testServer.getConfiguration().asMap())
                    .value(key, "wrong_4711")
                    .build();
            ContentStoreComponent contentStore = ContentStoreComponent.create(configuration);

            IllegalArgumentException refused = assertThrows(IllegalArgumentException.class,
                    () -> new WorkerService(configuration, health, null, contentStore));

            assertTrue(refused.getMessage().startsWith(key + " is not "), refused.getMessage());
            assertFalse(refused.getMessage().contains("4711"), refused.getMessage());
        }
    }
}
