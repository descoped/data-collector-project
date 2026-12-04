package io.descoped.dc.core;

import io.descoped.dc.core.EngineCase.Ending;
import io.descoped.dc.core.EngineCase.Message;
import io.descoped.dc.core.EngineCase.Status;
import io.descoped.dc.test.server.TestServer;
import io.descoped.dc.test.server.TestServerExtension;
import io.descoped.dc.test.simulator.ScriptedSource.Answer;
import io.descoped.dc.test.simulator.ScriptedSource.Received;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.extension.ExtendWith;

import javax.inject.Inject;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

/*
 * Pins of what a call nested under an item reads in today's engine (H2b and I2 of the engine inventory, X13 of its
 * odd behaviours), written as text on EngineCase, with the owner's case of nested fetches: a page of entities, each
 * entity fetches its document, and the document points to a referral that needs a fetch of its own. Each pins what
 * the engine does with that text, whether or not it is useful.
 */
@ExtendWith(TestServerExtension.class)
class NestedCallPinsTest {

    static final String TOPIC = "nested";
    static final String GET = "GET";
    static final String ENTITIES = "/entities?page=0";
    static final String DOCUMENT_E1 = "/documents/e1";
    static final String DOCUMENT_E2 = "/documents/e2";
    static final String THREADS = "data.collector.worker.threads";

    // the owner's case: page 0 of entities, each entity stores itself and fetches its document, which stores itself
    // and fetches the referral it points to, which stores itself
    static final String ENTITIES_FEED = """
            specification NESTED "entities" {
              topic "nested"
              var nextPage = "0"

              paginate loop {
                cursor fromPage = nextPage
                until nextPage is null
                read-ahead 1
                call page()
              }

              get page "https://source.test/entities?page=${fromPage}" {
                items jq '.entities[]' key jq '.id' {
                  store entity
                  call document(id = jq '.id')
                }
                next nextPage = jq '.next'
              }

              get document "https://source.test/documents/${id}" {
                store document
                call referral(ref = jq '.referral')
              }

              get referral "https://source.test/referrals/${ref}" {
                store referral
              }
            }
            """;

    @Inject
    TestServer testServer;

    static List<String> get(String... targets) {
        return Arrays.stream(targets).map(target -> GET + " " + target).toList();
    }

    // the entities of page 0 (with the given entities), an empty page 1, each document pointing to its referral, and
    // each referral
    static Answer entities(Received request, String entities) {
        String path = request.path();
        if ("/entities".equals(path)) {
            return Answer.json("0".equals(request.query("page")) ? """
                    {"entities": %s, "next": "1"}""".formatted(entities) : """
                    {"entities": []}""");
        }
        if (path.startsWith("/documents/")) {
            String id = path.substring("/documents/".length());
            return Answer.json("""
                    {"id": "%s", "referral": "%s-in-document"}""".formatted(id, id));
        }
        return Answer.json("""
                {"referral": "%s"}""".formatted(path));
    }

    // X13, H2b, the owner's case as written: the referral's argument is read from the entity, not from the document
    // the function just fetched. The entity has no referral, so the argument is null, the URL that reads it fails,
    // and so does the run; no referral is asked for. One thread, so the items run one after the other: e1 fails
    // first, and e2, which starts after the failure, runs no step (D7). On the engine that runs the model (X13 in
    // docs/new-engine.md), the argument is read from the document, and each entity's referral is fetched
    @Test
    @Tag("odd")
    @Timeout(120)
    void thatAReferralInAFetchedDocumentIsNotFollowed() throws Exception {
        try (EngineCase engineCase = EngineCase.of(testServer).configure(THREADS, "1")) {
            engineCase.source().script(request -> entities(request, """
                    [{"id": "e1"}, {"id": "e2"}]"""));
            Ending ending = engineCase.run(ENTITIES_FEED);
            if (EngineCase.onTheModelEngine()) {
                assertEquals(Status.COMPLETED, ending.status(), ending.causes()::toString);
                assertEquals(get(ENTITIES, DOCUMENT_E1, "/referrals/e1-in-document", DOCUMENT_E2, "/referrals/e2-in-document",
                        "/entities?page=1"), engineCase.source().lines());
                assertEquals(List.of("e1", "e2"), engineCase.positions(TOPIC));
                return;
            }

            assertEquals(Status.FAILED, ending.status());
            assertEquals(get(ENTITIES, DOCUMENT_E1), engineCase.source().lines());
            assertEquals(List.of(), engineCase.positions(TOPIC));
            assertEquals(List.of("CompletionException", "EvaluationException"), ending.kinds());
            assertEquals("EvaluationException: The expression ${ref} in url is null: a null cannot be written into a text",
                    ending.causes().get(1));
        }
    }

    // X13, H2b: when the entity has a referral of its own, that one is fetched, not the document's; every part is
    // stored at the entity's position. One thread, so the order of the requests is fixed: each entity's fetches, in
    // turn, and the next page once both entities are published (read-ahead 1). On the engine that runs the model (X13
    // in docs/new-engine.md), the document's referral is fetched
    @Test
    @Tag("odd")
    @Timeout(120)
    void thatAnArgumentTwoCallsBelowAnItemIsReadFromTheItem() throws Exception {
        try (EngineCase engineCase = EngineCase.of(testServer).configure(THREADS, "1")) {
            engineCase.source().script(request -> entities(request, """
                    [{"id": "e1", "referral": "e1-in-entity"}, {"id": "e2", "referral": "e2-in-entity"}]"""));
            Ending ending = engineCase.run(ENTITIES_FEED);

            String from = EngineCase.onTheModelEngine() ? "document" : "entity";
            assertEquals(Status.COMPLETED, ending.status());
            assertEquals(get(ENTITIES, DOCUMENT_E1, "/referrals/e1-in-" + from, DOCUMENT_E2, "/referrals/e2-in-" + from, "/entities?page=1"),
                    engineCase.source().lines());
            List<Message> messages = engineCase.messages(TOPIC);
            assertEquals(List.of("e1", "e2"), messages.stream().map(Message::position).toList());
            assertEquals(List.of("entity", "document", "referral", "manifest.json"), new ArrayList<>(messages.getFirst().contents().keySet()));
            assertEquals("{\"referral\": \"/referrals/e1-in-entity\"}", messages.getFirst().text("referral").replace("-in-" + from, "-in-entity"));
        }
    }

    // I2, X13: an each in a function called from an item splits the item, not that function's response, and so does
    // an each in a function called from that one; the call in each each reads the item's part. On the engine that
    // runs the model (I2 in docs/new-engine.md), each each splits the response of its own function
    @Test
    @Tag("odd")
    @Timeout(120)
    void thatAnEachBelowAnItemSplitsTheItem() throws Exception {
        try (EngineCase engineCase = EngineCase.of(testServer)) {
            engineCase.source().script(request -> Answer.json("/list".equals(request.path()) ? """
                    {"items": [{"id": "1", "parts": [{"name": "from-item"}]}]}""" : """
                    {"parts": [{"name": "from-doc-a"}, {"name": "from-doc-b"}]}"""));
            Ending ending = engineCase.run("""
                    specification NESTED "each below an item" {
                      topic "nested"

                      get list "https://source.test/list" {
                        items jq '.items[]' key jq '.id' {
                          store item
                          call doc(id = jq '.id')
                        }
                      }

                      get doc "https://source.test/doc/${id}" {
                        each jq '.parts[]' {
                          call part(name = jq '.name')
                        }
                        call sub()
                      }

                      get sub "https://source.test/sub/${id}" {
                        each jq '.parts[]' {
                          call deeper(name = jq '.name')
                        }
                      }

                      get part "https://source.test/part/${name}" {
                      }

                      get deeper "https://source.test/deeper/${name}" {
                      }
                    }
                    """);

            assertEquals(Status.COMPLETED, ending.status());
            assertEquals(EngineCase.onTheModelEngine()
                            ? get("/list", "/doc/1", "/part/from-doc-a", "/part/from-doc-b", "/sub/1", "/deeper/from-doc-a", "/deeper/from-doc-b")
                            : get("/list", "/doc/1", "/part/from-item", "/sub/1", "/deeper/from-item"),
                    engineCase.source().lines());
            assertEquals(List.of("1"), engineCase.positions(TOPIC));
        }
    }
}
