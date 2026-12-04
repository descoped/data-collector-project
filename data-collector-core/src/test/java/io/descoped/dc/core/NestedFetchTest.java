package io.descoped.dc.core;

import io.descoped.dc.core.EngineCase.Ending;
import io.descoped.dc.core.EngineCase.Message;
import io.descoped.dc.core.EngineCase.Status;
import io.descoped.dc.test.server.TestServer;
import io.descoped.dc.test.server.TestServerExtension;
import io.descoped.dc.test.simulator.ScriptedSource.Answer;
import io.descoped.dc.test.simulator.ScriptedSource.Received;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.extension.ExtendWith;

import javax.inject.Inject;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;

/*
 * The owner's case of nested fetches: a page of entities; each entity fetches its document; the document names a
 * referral, fetched with the id the document gives; the referral names a second document, fetched with the id the
 * referral gives. Each called function reads the response it fetched itself, so one record per entity holds all four
 * parts. Today's engine reads the arguments of every call under an item from the item (X13 in docs/new-engine.md),
 * so it cannot follow the referral: the test asserts each engine's own outcome.
 */
@ExtendWith(TestServerExtension.class)
class NestedFetchTest {

    static final String TOPIC = "nested";

    static final String FEED = """
            specification NESTED "nested fetches" {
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
                call referred(doc = jq '.document')
              }

              get referred "https://source.test/documents/${doc}" {
                store referred
              }
            }
            """;

    @Inject
    TestServer testServer;

    // page 0 holds the entities e1 and e2, page 1 none; document x names referral r-x, referral r-x names document
    // x-referred
    static Answer answer(Received request) {
        String path = request.path();
        if ("/entities".equals(path)) {
            return Answer.json("0".equals(request.query("page")) ? """
                    {"entities": [{"id": "e1"}, {"id": "e2"}], "next": "1"}""" : """
                    {"entities": []}""");
        }
        if (path.startsWith("/documents/")) {
            String id = path.substring("/documents/".length());
            return Answer.json(id.endsWith("-referred") ? """
                    {"referred": "%s"}""".formatted(id) : """
                    {"id": "%s", "referral": "r-%s"}""".formatted(id, id));
        }
        String ref = path.substring("/referrals/".length());
        return Answer.json("""
                {"ref": "%s", "document": "%s-referred"}""".formatted(ref, ref.substring(2)));
    }

    @Test
    @Timeout(120)
    void eachCalledFunctionReadsTheResponseItFetched() throws Exception {
        try (EngineCase engineCase = EngineCase.of(testServer).configure("data.collector.worker.threads", "1")) {
            engineCase.source().script(NestedFetchTest::answer);
            Ending ending = engineCase.run(FEED);

            if (EngineCase.onTheModelEngine()) {
                assertEquals(Status.COMPLETED, ending.status(), () -> String.valueOf(ending.causes()));
                assertEquals(Stream.of("/entities?page=0", "/entities?page=1",
                                "/documents/e1", "/referrals/r-e1", "/documents/e1-referred",
                                "/documents/e2", "/referrals/r-e2", "/documents/e2-referred")
                                .map(target -> "GET " + target).sorted().toList(),
                        engineCase.source().lines().stream().sorted().toList());
                List<Message> messages = engineCase.messages(TOPIC);
                assertEquals(List.of("e1", "e2"), messages.stream().map(Message::position).toList());
                for (Message message : messages) {
                    String id = message.position();
                    assertEquals(List.of("entity", "document", "referral", "referred", "manifest.json"),
                            new ArrayList<>(message.contents().keySet()));
                    assertEquals("{\"id\":\"" + id + "\"}", message.text("entity"));
                    assertEquals("{\"id\": \"" + id + "\", \"referral\": \"r-" + id + "\"}", message.text("document"));
                    assertEquals("{\"ref\": \"r-" + id + "\", \"document\": \"" + id + "-referred\"}", message.text("referral"));
                    assertEquals("{\"referred\": \"" + id + "-referred\"}", message.text("referred"));
                }
            } else {
                // the referral's argument is read from the entity, which has none: the URL that reads it is null, the
                // run fails, and no referral is asked for. One place, so e2 never starts
                assertEquals(Status.FAILED, ending.status());
                assertEquals(List.of("GET /entities?page=0", "GET /documents/e1"), engineCase.source().lines());
                assertEquals(List.of(), engineCase.positions(TOPIC));
                assertEquals("EvaluationException: The expression ${ref} in url is null: a null cannot be written into a text",
                        ending.causes().get(1));
            }
        }
    }
}
