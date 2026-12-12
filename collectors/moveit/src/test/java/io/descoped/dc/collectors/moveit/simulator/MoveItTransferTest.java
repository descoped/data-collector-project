package io.descoped.dc.collectors.moveit.simulator;

import io.descoped.dc.testkit.simulator.SourceHost;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/*
 * The answers of the simulated MOVEit Transfer that the golden runs do not reach: a refused grant, calls without the
 * token, unknown folders and files, and the page past the last. The server is served on the kit's host, and asked with
 * a plain client.
 */
class MoveItTransferTest {

    static final String[] AUTH = {"Authorization", "Bearer " + MoveItTransfer.TOKEN};

    final MoveItTransfer moveIt = new MoveItTransfer("https://moveit.example.com");
    final SourceHost host = SourceHost.start().serve("moveit", moveIt);

    @AfterEach
    void close() {
        host.close();
    }

    HttpResponse<String> send(HttpRequest.Builder request) throws IOException, InterruptedException {
        try (HttpClient client = HttpClient.newHttpClient()) {
            return client.send(request.build(), HttpResponse.BodyHandlers.ofString());
        }
    }

    URI uri(String path) {
        return URI.create(host.url("moveit") + MoveItTransfer.API + path);
    }

    HttpResponse<String> get(String path, String... headers) throws IOException, InterruptedException {
        HttpRequest.Builder request = HttpRequest.newBuilder(uri(path)).GET();
        if (headers.length > 0) {
            request.headers(headers);
        }
        return send(request);
    }

    HttpResponse<String> token(String form) throws IOException, InterruptedException {
        return send(HttpRequest.newBuilder(uri("/token")).POST(HttpRequest.BodyPublishers.ofString(form)));
    }

    @Test
    void thatOnlyTheUsersPasswordGivesAToken() throws Exception {
        HttpResponse<String> refused = token("grant_type=password&username=" + MoveItTransfer.USERNAME
                + "&password=wrong");
        assertEquals(400, refused.statusCode());
        assertTrue(refused.body().startsWith("{\"error\":\"invalid_grant\""), refused.body());
        HttpResponse<String> granted = token("grant_type=password&username=" + MoveItTransfer.USERNAME
                + "&password=" + MoveItTransfer.PASSWORD);
        assertEquals(200, granted.statusCode());
        assertTrue(granted.body().startsWith("{\"access_token\":\"" + MoveItTransfer.TOKEN
                + "\",\"token_type\":\"bearer\""), granted.body());
    }

    @Test
    void thatCallsNeedTheTokenAndUnknownThingsAreNotFound() throws Exception {
        assertEquals(401, get("/folders").statusCode());
        assertEquals(401, get("/folders", "Authorization", "Bearer made-up").statusCode());
        assertEquals(200, get("/folders", AUTH).statusCode());
        assertEquals(404, get("/folders/1/files", AUTH).statusCode());
        assertEquals(404, get("/folders/" + MoveItTransfer.ROOT_ID + "/files/1/download", AUTH).statusCode());
        assertTrue(get("/folders/100000003/files", AUTH).body().startsWith("{\"items\":[],\"paging\":{\"page\":1,"),
                "an empty folder");
        String past = get("/folders/" + MoveItTransfer.ROOT_ID + "/files?page=6&perPage=5", AUTH).body();
        assertTrue(past.startsWith("{\"items\":[],\"paging\":{\"page\":6,\"perPage\":5,\"totalItems\":23,"
                + "\"totalPages\":5}"), past);
        assertEquals(7, moveIt.requests().size(), "each request is kept");
    }
}
