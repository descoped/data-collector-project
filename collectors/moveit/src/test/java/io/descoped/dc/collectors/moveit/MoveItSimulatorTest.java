package io.descoped.dc.collectors.moveit;

import io.descoped.dc.test.server.TestServer;
import io.descoped.dc.test.server.TestServerExtension;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import javax.inject.Inject;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/*
 * The answers of the simulated MOVEit Transfer that the golden runs do not reach: a refused grant, calls without the
 * token, unknown folders and files, and the page past the last. A plain client, because TestClient adds the test
 * server's own Authorization header.
 */
@ExtendWith(TestServerExtension.class)
class MoveItSimulatorTest {

    static final String API = "/simulated/moveit" + MoveItSimulator.API;
    static final String[] AUTH = {"Authorization", "Bearer " + MoveItSimulator.TOKEN};

    @Inject
    TestServer testServer;

    @BeforeEach
    void reset() {
        MoveItSources.moveIt().reset();
    }

    HttpResponse<String> send(HttpRequest.Builder request) throws IOException, InterruptedException {
        try (HttpClient client = HttpClient.newHttpClient()) {
            return client.send(request.build(), HttpResponse.BodyHandlers.ofString());
        }
    }

    HttpResponse<String> get(String uri, String... headers) throws IOException, InterruptedException {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create(testServer.testURL(API + uri))).GET();
        if (headers.length > 0) {
            request.headers(headers);
        }
        return send(request);
    }

    HttpResponse<String> token(String form) throws IOException, InterruptedException {
        return send(HttpRequest.newBuilder(URI.create(testServer.testURL(API + "/token"))).POST(HttpRequest.BodyPublishers.ofString(form)));
    }

    @Test
    void thatOnlyTheUsersPasswordGivesAToken() throws Exception {
        HttpResponse<String> refused = token("grant_type=password&username=" + MoveItSimulator.USERNAME + "&password=wrong");
        assertEquals(400, refused.statusCode());
        assertTrue(refused.body().startsWith("{\"error\":\"invalid_grant\""), refused.body());
        HttpResponse<String> granted = token("grant_type=password&username=" + MoveItSimulator.USERNAME + "&password=" + MoveItSimulator.PASSWORD);
        assertEquals(200, granted.statusCode());
        assertTrue(granted.body().startsWith("{\"access_token\":\"" + MoveItSimulator.TOKEN + "\",\"token_type\":\"bearer\""), granted.body());
    }

    @Test
    void thatCallsNeedTheTokenAndUnknownThingsAreNotFound() throws Exception {
        assertEquals(401, get("/folders").statusCode());
        assertEquals(401, get("/folders", "Authorization", "Bearer made-up").statusCode());
        assertEquals(200, get("/folders", AUTH).statusCode());
        assertEquals(404, get("/folders/1/files", AUTH).statusCode());
        assertEquals(404, get("/folders/" + MoveItSimulator.ROOT_ID + "/files/1/download", AUTH).statusCode());
        assertTrue(get("/folders/100000003/files", AUTH).body().startsWith("{\"items\":[],\"paging\":{\"page\":1,"), "an empty folder");
        String past = get("/folders/" + MoveItSimulator.ROOT_ID + "/files?page=6&perPage=5", AUTH).body();
        assertTrue(past.startsWith("{\"items\":[],\"paging\":{\"page\":6,\"perPage\":5,\"totalItems\":23,\"totalPages\":5}"), past);
    }
}
