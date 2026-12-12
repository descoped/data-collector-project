package io.descoped.dc.server;

import io.descoped.dc.test.client.ResponseHelper;
import io.descoped.dc.test.client.TestClient;
import io.descoped.dc.test.server.TestServerExtension;
import io.descoped.dc.test.source.EventFeed;
import io.descoped.dc.testkit.simulator.SourceHost;
import io.undertow.util.StatusCodes;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import javax.inject.Inject;
import java.io.IOException;
import java.nio.file.Files;

@ExtendWith(TestServerExtension.class)
class DockerServerTest {

    private static final Logger LOG = LoggerFactory.getLogger(DockerServerTest.class);

    @Inject
    TestClient client;

    final SourceHost feed = EventFeed.serve();

    @AfterEach
    void stopTheFeed() {
        feed.close();
    }

    @Test
    void testPingServer() {
        client.get("/ping").expect200Ok();
    }

    @Test
    void testPutTask() throws InterruptedException, IOException {
        String spec = Files.readString(SpecificationTexts.PAGE_TEST).replace("http://0.0.0.0:PORT", EventFeed.root(feed));
        client.put("/tasks", spec).expect201Created();
        LOG.trace("list: {}", client.get("/tasks").expect200Ok().body());
        client.put("/tasks", spec).expectAnyOf(StatusCodes.CONFLICT);
        Thread.sleep(3000);
    }

    @Test
    void testHealth() {
        ResponseHelper<String> responseHelper = client.get("/health?config&contexts&threads").expect200Ok();
        System.out.printf("health:%n%s%n", responseHelper.body());
    }
}
