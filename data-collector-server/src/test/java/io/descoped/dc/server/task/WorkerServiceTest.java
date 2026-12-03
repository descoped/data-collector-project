package io.descoped.dc.server.task;

import io.descoped.dc.api.Specification;
import io.descoped.dc.api.node.builder.SpecificationBuilder;
import io.descoped.dc.api.plan.Diagnostic;
import io.descoped.dc.application.health.HealthResourceFactory;
import io.descoped.dc.server.content.ContentStoreComponent;
import io.descoped.dc.server.specification.RefusedSpecificationException;
import io.descoped.dc.test.client.TestClient;
import io.descoped.dc.test.server.TestServer;
import io.descoped.dc.test.server.TestServerExtension;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import javax.inject.Inject;

import java.util.function.BiFunction;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static io.descoped.dc.api.Builders.security;
import static io.descoped.dc.api.Builders.addContent;
import static io.descoped.dc.api.Builders.context;
import static io.descoped.dc.api.Builders.execute;
import static io.descoped.dc.api.Builders.get;
import static io.descoped.dc.api.Builders.nextPage;
import static io.descoped.dc.api.Builders.paginate;
import static io.descoped.dc.api.Builders.parallel;
import static io.descoped.dc.api.Builders.publish;
import static io.descoped.dc.api.Builders.regex;
import static io.descoped.dc.api.Builders.sequence;
import static io.descoped.dc.api.Builders.status;
import static io.descoped.dc.api.Builders.whenVariableIsNull;
import static io.descoped.dc.api.Builders.xpath;
import static org.junit.jupiter.api.Assertions.assertTrue;

@ExtendWith(TestServerExtension.class)
class WorkerServiceTest {

    static final BiFunction<String, String, SpecificationBuilder> specificationBuilderSupplier = (baseURL, failAtQueryString) -> Specification.start("WORKER-TEST", "paginate mock service", "page-loop")
            .configure(context()
                    .topic("topic")
                    .header("accept", "application/xml")
                    .header("origin", "http://localhost")
                    .variable("baseURL", baseURL)
                    .variable("nextPosition", "${contentStream.lastOrInitialPosition(1)}")
            )
            .function(paginate("page-loop")
                    .variable("fromPosition", "${nextPosition}")
                    .addPageContent("fromPosition")
                    .iterate(execute("page"))
                    .prefetchThreshold(5)
                    .until(whenVariableIsNull("nextPosition"))
            )
            .function(get("page")
                    .url("${baseURL}/api/events?position=${fromPosition}&pageSize=10")
                    .validate(status().successRange(200, 299).failRange(300, 599))
                    .pipe(sequence(xpath("/feed/entry"))
                            .expected(xpath("/entry/id"))
                    )
                    .pipe(nextPage()
                            .output("nextPosition", regex(xpath("/feed/link[@rel=\"next\"]/@href"), "(?<=[?&]position=)[^&]*"))
                    )
                    .pipe(parallel(xpath("/feed/entry"))
                            .variable("position", xpath("/entry/id"))
                            .pipe(addContent("${position}", "entry"))
                            .pipe(execute("event-doc")
                                    .inputVariable("eventId", xpath("/entry/event-id"))
                            )
                            .pipe(publish("${position}"))
                    )
                    .returnVariables("nextPosition")
            )
            .function(get("event-doc")
                    .url("${baseURL}/api/events/${eventId}?type=event" + failAtQueryString)
                    .pipe(addContent("${position}", "event-doc"))
            );

    @Inject
    TestClient client;

    @Inject
    TestServer testServer;

    @Test
    void testWorkerService() throws InterruptedException {
        WorkerService workerService = new WorkerService(testServer.getConfiguration(),
                HealthResourceFactory.create(),
                null,
                ContentStoreComponent.create(testServer.getConfiguration()));

        SpecificationBuilder specificationBuilder = specificationBuilderSupplier.apply(testServer.testURL(""), "");
        String workerId = workerService.createOrRejectTask(specificationBuilder.end());
        workerService.createOrRejectTask(specificationBuilder.end());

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

        SpecificationBuilder specificationBuilder = specificationBuilderSupplier.apply(testServer.testURL(""), "&failWithStatusCode=404&failAt=1005");
        try {
            workerService.createOrRejectTask(specificationBuilder.end());

            Thread.sleep(3000);
        } finally {
            assertTrue(workerService.list().isEmpty(), "Task list should be empty!");
        }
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
        Specification specification = Specification.start("S8", "names a bundle", "list")
                .configure(context().topic("s8"))
                .configure(security().sslBundleName("a-bundle"))
                .function(get("list").url(testServer.testURL("/api/events?position=1&pageSize=1")))
                .end();

        RefusedSpecificationException refused = assertThrows(RefusedSpecificationException.class, () -> workerService.createOrRejectTask(specification));

        Diagnostic diagnostic = refused.diagnostics().getFirst();
        assertEquals("security.unknown-bundle", diagnostic.code());
        assertTrue(diagnostic.message().contains("a-bundle") && diagnostic.message().contains("data.collector.certs.directory"), diagnostic.message());
        assertTrue(workerService.list().isEmpty());
    }
}
