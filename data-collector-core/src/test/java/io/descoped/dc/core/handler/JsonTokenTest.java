package io.descoped.dc.core.handler;

import io.descoped.dc.api.handler.DocumentParserFeature;
import io.descoped.dc.api.http.Client;
import io.descoped.dc.api.http.Request;
import io.descoped.dc.api.http.Response;
import io.descoped.dc.api.node.JsonToken;
import io.descoped.dc.test.client.TestClient;
import io.descoped.dc.test.server.TestServer;
import io.descoped.dc.test.server.TestServerExtension;
import io.descoped.dc.core.document.TempFileBodyHandler;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import javax.inject.Inject;
import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

/*
 * The JSON item stream: its parser, and a gzip page streamed to a file. The runs that read a page with json-items are
 * written as text in RunPinsTest.
 */
@ExtendWith(TestServerExtension.class)
class JsonTokenTest {

    static final Logger LOG = LoggerFactory.getLogger(JsonTokenTest.class);

    static final String JSON_ARRAY = "[{\"id\":\"1\",\"event-id\":\"1001\"},{\"id\":\"2\",\"event-id\":\"1002\"},{\"id\":\"3\",\"event-id\":\"1003\"},{\"id\":\"4\",\"event-id\":\"1004\"},{\"id\":\"5\",\"event-id\":\"1005\"},{\"id\":\"6\",\"event-id\":\"1006\"},{\"id\":\"7\",\"event-id\":\"1007\"},{\"id\":\"8\",\"event-id\":\"1008\"},{\"id\":\"9\",\"event-id\":\"1009\"},{\"id\":\"10\",\"event-id\":\"1010\"}]";

    @Inject
    TestServer server;

    @Inject
    TestClient client;

    @Test
    void jsonTokenDocumentParser() {
        DocumentParserFeature parser = Queries.parserFor(JsonToken.class);
        InputStream source = new ByteArrayInputStream(JSON_ARRAY.getBytes());
        List<Object> entries = new ArrayList<>();
        parser.tokenDeserializer(source, entry -> {
            LOG.trace("{}", new String(parser.serialize(entry)));
            entries.add(entry);
        });
        assertEquals(10, entries.size());
    }

    @Test
    void getJsonArray() throws IOException {
        Request request = Request.newRequestBuilder()
                .url(server.testURL("/api/events?gzip=true&position=1&pageSize=10"))
                .GET()
                .build();

        Response response = Client.newClient()
                .sendAsync(request, TempFileBodyHandler.ofFile())
                .thenApply(this::validate)
                .join();

        TempFileBodyHandler fileBodyHandler = (TempFileBodyHandler) response.<Path>bodyHandler().orElseThrow();
        LOG.trace("Response [{}]:", response.statusCode());
        try (BufferedReader reader = Files.newBufferedReader(fileBodyHandler.body())) {
            String line;
            while ((line = reader.readLine()) != null) {
                System.out.printf("%s%n", line);
            }
        } finally {
            fileBodyHandler.dispose();
        }
    }

    private Response validate(Response response) {
        if (response.statusCode() != 200) {
            throw new IllegalStateException("Expected 200 OK");
        }
        return response;
    }
}
