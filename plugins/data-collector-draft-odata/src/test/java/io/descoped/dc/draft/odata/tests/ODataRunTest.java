package io.descoped.dc.draft.odata.tests;

import io.descoped.dc.api.draft.ApiDocumentException;
import io.descoped.dc.testkit.SpecificationCase;
import io.descoped.dc.testkit.draft.Drafts;
import io.descoped.dc.testkit.simulator.OAuthIssuer;
import io.descoped.dc.testkit.simulator.ScriptedSource.Answer;
import io.descoped.dc.testkit.simulator.ScriptedSource.Received;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The draft of the made-up shop's orders runs as drafted, on dc's engine: the login the document declares, served by
 * the kit's issuer at the issuer the document names; three pages by the next link and a delta link on the last; a
 * second pass from the carried link with a changed and a removed order; and a third whose link the service has
 * forgotten, answered 410 Gone, which starts a new pass that lists the orders again from the start.
 */
class ODataRunTest {

    private static final String SERVICE = "https://shop.example.test";
    private static final String ISSUER_ORIGIN = "https://login.shop.example.test";
    private static final String TOPIC = "shop-orders";
    private static final String ORDERS = "/odata/Orders";

    @TempDir
    Path secrets;

    private OAuthIssuer issuer;
    private Shop shop;

    @BeforeEach
    void layOut() {
        issuer = new OAuthIssuer(ISSUER_ORIGIN, "/shop").client("dc-drafts", "the secret");
        shop = new Shop();
    }

    @Test
    void theDraftRunsAsDrafted() throws ApiDocumentException, InterruptedException {
        String text = Drafts.draft(OData.reader(), OData.document(OData.ANNOTATED, SERVICE + "/odata"),
                List.of("/Orders"), "SHOP-ORDERS", null).text();
        try (SpecificationCase shopCase = SpecificationCase.open().scripted(SERVICE).scripted(ISSUER_ORIGIN)
                .configure("spec.ShopLogin.clientId", "dc-drafts")
                .configure("spec.Machine.clientId", "dc-machine")
                .bindIssuers("ShopLogin-client-secret", issuer.issuer())
                .bindIssuers("Machine-client-secret", "https://issuer.invalid/")
                .secrets(secrets, Map.of("ShopLogin-client-secret", "the secret",
                        "Machine-client-secret", "never used"))) {
            shopCase.source().script(request -> issuer.serves(request) ? issuer.answer(request)
                    : shop.answer(request));

            shopCase.run(text).assertCompleted();
            assertEquals(List.of("1@1", "2@1", "3@1", "4@1", "5@1"), shopCase.positions(TOPIC));
            List<String> first = shop.lines();
            assertEquals(List.of("GET /odata/Orders", "GET /odata/Orders?$skiptoken=2",
                    "GET /odata/Orders?$skiptoken=4"), first);
            assertEquals("odata.track-changes", shop.requests.getFirst().header("Prefer"));
            assertTrue(shop.requests.stream().allMatch(request -> request.header("Authorization") != null
                    && request.header("Authorization").startsWith("Bearer ")), "every request has the login's token");

            shop.change("2", 2).remove("3");
            shopCase.run(text).assertCompleted();
            assertEquals(List.of("1@1", "2@1", "3@1", "4@1", "5@1", "2@2", "3@deleted"), shopCase.positions(TOPIC));
            assertEquals("GET /odata/Orders?$deltatoken=d1", shop.lines().get(first.size()));

            shop.forget().add("6");
            int before = shop.lines().size();
            shopCase.run(text).assertCompleted();
            // the restart is a new pass of the listing, which writes every order it lists
            assertEquals(List.of("1@1", "2@1", "3@1", "4@1", "5@1", "2@2", "3@deleted", "1@1", "2@2", "4@1", "5@1",
                    "6@1"), shopCase.positions(TOPIC));
            List<String> third = shop.lines().subList(before, shop.lines().size());
            assertEquals("GET /odata/Orders?$deltatoken=d2", third.getFirst());
            assertEquals("GET /odata/Orders", third.get(1));
        }
    }

    // a made-up OData 4.01 service of orders: a listing in pages of two, by $skiptoken, with a delta link on its last
    // page; a delta link gives the changes since it was given, and one the service has forgotten is answered 410
    private static final class Shop {

        private final Map<String, Long> orders = new LinkedHashMap<>();
        private final List<String> changed = new ArrayList<>();
        private final List<Received> requests = new ArrayList<>();
        private int link;
        private boolean forgotten;

        Shop() {
            for (String id : List.of("1", "2", "3", "4", "5")) {
                orders.put(id, 1L);
            }
        }

        synchronized Shop change(String id, long version) {
            orders.put(id, version);
            changed.add(id);
            return this;
        }

        synchronized Shop remove(String id) {
            orders.remove(id);
            changed.add(id);
            return this;
        }

        synchronized Shop add(String id) {
            orders.put(id, 1L);
            return this;
        }

        synchronized Shop forget() {
            forgotten = true;
            return this;
        }

        synchronized List<String> lines() {
            return requests.stream().map(Received::line).toList();
        }

        synchronized Answer answer(Received request) {
            requests.add(request);
            if (!request.path().equals(ORDERS)) {
                return Answer.json(404, "{}");
            }
            String deltaToken = request.query("$deltatoken");
            if (deltaToken != null) {
                if (forgotten) {
                    return new Answer(410, "application/json", "{\"error\":{\"code\":\"gone\"}}"
                            .getBytes(StandardCharsets.UTF_8), Duration.ZERO);
                }
                StringBuilder value = new StringBuilder();
                for (String id : changed) {
                    Long version = orders.get(id);
                    value.append(value.isEmpty() ? "" : ",").append(version == null
                            ? "{\"@removed\":{\"reason\":\"deleted\"},\"Id\":\"" + id + "\"}"
                            : order(id, version));
                }
                changed.clear();
                return page(value.toString(), null);
            }
            List<String> ids = new ArrayList<>(orders.keySet());
            String skip = request.query("$skiptoken");
            int from = skip == null ? 0 : Integer.parseInt(skip);
            int to = Math.min(from + 2, ids.size());
            StringBuilder value = new StringBuilder();
            for (String id : ids.subList(from, to)) {
                value.append(value.isEmpty() ? "" : ",").append(order(id, orders.get(id)));
            }
            return page(value.toString(), to < ids.size() ? SERVICE + ORDERS + "?$skiptoken=" + to : null);
        }

        private Answer page(String value, String next) {
            String end = next != null ? "\"@nextLink\":\"" + next + "\""
                    : "\"@deltaLink\":\"" + SERVICE + ORDERS + "?$deltatoken=d" + (++link) + "\"";
            return Answer.json(200, "{\"@context\":\"" + SERVICE + "/odata/$metadata#Orders\",\"value\":[" + value
                    + "]," + end + "}");
        }

        private static String order(String id, long version) {
            return "{\"Id\":\"" + id + "\",\"Version\":" + version + ",\"Customer\":\"c" + id + "\"}";
        }
    }
}
