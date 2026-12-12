package io.descoped.dc.draft.openapi.tests;

import io.descoped.dc.api.draft.ApiDocumentException;
import io.descoped.dc.testkit.SpecificationCase;
import io.descoped.dc.testkit.draft.Drafts;
import io.descoped.dc.testkit.simulator.OAuthIssuer;
import io.descoped.dc.testkit.simulator.ScriptedSource.Answer;
import io.descoped.dc.testkit.simulator.ScriptedSource.Received;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The draft of the made-up help desk's tickets runs as drafted, on dc's engine: the OpenID Connect login the document
 * declares, served by the kit's issuer at the issuer its discovery URL names; the tickets in pages of two by the
 * cursor each page gives in its body, which the next request sends back as a parameter; a later run, which asks the
 * last page again and writes what it gained, as the draft's comment says; and a run stopped at a ticket and resumed,
 * which keeps the stream's guarantees.
 */
class OpenApiRunTest {

    private static final String SERVICE = "https://helpdesk.example.test";
    private static final String ISSUER_ORIGIN = "https://login.helpdesk.example.test";
    private static final String TOPIC = "helpdesk-tickets";
    private static final String TICKETS = "/api/v1/tickets";
    private static final String CLIENT_ID = "dc-drafts";
    private static final String CLIENT_SECRET = "the secret";
    private static final String SECRET_NAME = "oidc-client-secret";

    @TempDir
    Path secrets;

    private OAuthIssuer issuer;
    private Desk desk;

    @BeforeEach
    void layOut() {
        issuer = new OAuthIssuer(ISSUER_ORIGIN, "/tenant", "/tenant/token", OAuthIssuer.Discovery.OPENID)
                .client(CLIENT_ID, CLIENT_SECRET);
        desk = new Desk();
    }

    @Test
    void theDraftRunsAsDrafted() throws ApiDocumentException, InterruptedException {
        String text = draft();
        try (SpecificationCase deskCase = deskCase()) {
            deskCase.run(text).assertCompleted();
            assertEquals(List.of("t1@1", "t2@1", "t3@1", "t4@1", "t5@1"), deskCase.positions(TOPIC));
            List<String> first = desk.lines();
            assertEquals(List.of("GET " + TICKETS + "?limit=100", "GET " + TICKETS + "?limit=100&cursor=c%2B2",
                    "GET " + TICKETS + "?limit=100&cursor=c%2B4"), first);
            assertTrue(desk.requests.stream().allMatch(request -> request.header("Authorization") != null
                    && request.header("Authorization").startsWith("Bearer ")), "every request has the login's token");
            assertEquals(1, issuer.issued(), "one token for the run");

            desk.put("t2", 2).put("t6", 1);
            deskCase.run(text).assertCompleted();
            // a feed that ended asks its last page again, and writes what that page gained: the new ticket, and not
            // the new version of a ticket on an earlier page, as the draft's comment on its changes says
            assertEquals(List.of("t1@1", "t2@1", "t3@1", "t4@1", "t5@1", "t6@1"), deskCase.positions(TOPIC));
            assertEquals(List.of("GET " + TICKETS + "?limit=100&cursor=c%2B4"),
                    desk.lines().subList(first.size(), desk.lines().size()));
        }
    }

    @Test
    void aStoppedRunResumes() throws ApiDocumentException, InterruptedException {
        String text = draft();
        try (SpecificationCase deskCase = deskCase()) {
            deskCase.assertResumes(text, TOPIC, "t3@1");
        }
    }

    private static String draft() throws ApiDocumentException {
        return Drafts.draft(OpenApi.reader(), OpenApi.document(OpenApi.HELPDESK, SERVICE + "/api/v1"),
                List.of("/tickets"), "HELPDESK-TICKETS", null).text();
    }

    private SpecificationCase deskCase() {
        SpecificationCase deskCase = SpecificationCase.open().scripted(SERVICE).scripted(ISSUER_ORIGIN)
                .configure("spec.oidc.clientId", CLIENT_ID)
                .bindIssuers(SECRET_NAME, issuer.issuer())
                .secrets(secrets, Map.of(SECRET_NAME, CLIENT_SECRET));
        deskCase.source().script(request -> issuer.serves(request) ? issuer.answer(request) : desk.answer(request));
        return deskCase;
    }

    // a made-up help desk's tickets: a listing in pages of two, each page with the cursor of the next in its body, a
    // cursor with a character that a query encodes
    private static final class Desk {

        private final Map<String, Long> tickets = new LinkedHashMap<>();
        private final List<Received> requests = new ArrayList<>();

        Desk() {
            for (String id : List.of("t1", "t2", "t3", "t4", "t5")) {
                tickets.put(id, 1L);
            }
        }

        synchronized Desk put(String id, long version) {
            tickets.put(id, version);
            return this;
        }

        synchronized List<String> lines() {
            return requests.stream().map(Received::line).toList();
        }

        synchronized Answer answer(Received request) {
            requests.add(request);
            if (!request.path().equals(TICKETS) || !"100".equals(request.query("limit"))) {
                return Answer.json(404, "{}");
            }
            List<String> ids = new ArrayList<>(tickets.keySet());
            String cursor = request.query("cursor");
            int from = cursor == null ? 0 : Integer.parseInt(cursor.substring("c+".length()));
            int to = Math.min(from + 2, ids.size());
            StringBuilder data = new StringBuilder();
            for (String id : ids.subList(from, to)) {
                data.append(data.isEmpty() ? "" : ",").append("{\"id\":\"").append(id).append("\",\"version\":")
                        .append(tickets.get(id)).append(",\"subject\":\"Ticket ").append(id).append("\"}");
            }
            String next = to < ids.size() ? "\"c+" + to + "\"" : "null";
            return Answer.json(200, "{\"data\":[" + data + "],\"meta\":{\"next_cursor\":" + next + "}}");
        }
    }
}
