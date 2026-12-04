package io.descoped.dc.server;

import io.descoped.dc.api.http.HttpStatus;
import io.descoped.dc.api.util.CommonUtils;
import io.descoped.dc.test.client.ResponseHelper;
import io.descoped.dc.test.client.TestClient;
import io.descoped.dc.test.server.TestServer;
import io.descoped.dc.test.server.TestServerExtension;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import javax.inject.Inject;

@ExtendWith(TestServerExtension.class)
class DockerServerTest {

    private static final Logger LOG = LoggerFactory.getLogger(DockerServerTest.class);

    @Inject
    TestServer server;

    @Inject
    TestClient client;

    @Test
    void testPingServer() {
        client.get("/ping").expect200Ok();
    }

    @Test
    void testMockServer() {
        client.get("/api/events").expect200Ok();
    }

    @Test
    void testPutTask() throws InterruptedException {
        String spec = CommonUtils.readFileOrClasspathResource("worker.config/page-test.dc").replace("PORT", Integer.valueOf(server.getTestServerServicePort()).toString());
        client.put("/tasks", spec).expect201Created();
        LOG.trace("list: {}", client.get("/tasks").expect200Ok().body());
        client.put("/tasks", spec).expectAnyOf(HttpStatus.HTTP_CONFLICT.code());
        Thread.sleep(3000);
    }

    @Test
    void testHealth() {
        ResponseHelper<String> responseHelper = client.get("/health?config&contexts&threads").expect200Ok();
        System.out.printf("health:%n%s%n", responseHelper.body());
    }
}
