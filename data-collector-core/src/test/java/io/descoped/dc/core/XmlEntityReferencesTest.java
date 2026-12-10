package io.descoped.dc.core;

import io.descoped.dc.core.executor.WorkerStatus;
import io.descoped.dc.test.server.TestServer;
import io.descoped.dc.test.server.TestServerExtension;
import io.descoped.dc.testkit.simulator.ScriptedSource.Answer;
import io.descoped.dc.testkit.Ending;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import javax.inject.Inject;
import javax.xml.stream.XMLInputFactory;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.assertEquals;

/*
 * An XML answer may hold any number of entity references, such as the &amp; of every URL with a query: the JDK's
 * parsers stop at 100,000 characters of them by default, whether the whole document is read (xpath) or its entries one
 * at a time (xml-items). A document with a DOCTYPE, which could declare an entity that grows, is still refused.
 *
 * The server has no StAX parser but the JDK's. The tests have Woodstox beside it, which XMLInputFactory.newFactory()
 * would give. dc asks for the JDK's by name; the system property below makes newFactory() give the JDK's too, so a
 * parser asked for that way cannot pass here and fail in the server.
 */
@ExtendWith(TestServerExtension.class)
class XmlEntityReferencesTest {

    static final String PAGE = """
            specification ENTITIES "entity references" {
              uses api 1, xpath 1
              topic "entities"

              get page "https://source.test/page" {
                items %s key xpath '/entry/id' {
                  store entry
                }
              }
            }
            """;

    static final String STAX = "javax.xml.stream.XMLInputFactory";

    @Inject
    TestServer testServer;

    private String before;

    @BeforeEach
    void theJdksStaxParserAsInTheServer() {
        before = System.setProperty(STAX, XMLInputFactory.newDefaultFactory().getClass().getName());
    }

    @AfterEach
    void theStaxParserAsBefore() {
        if (before == null) {
            System.clearProperty(STAX);
        } else {
            System.setProperty(STAX, before);
        }
    }

    // three entries with 60,000 references each: more than the JDK's 100,000 in the document, and so in all three
    static String feed() {
        return IntStream.rangeClosed(1, 3)
                .mapToObj(id -> "<entry><id>" + id + "</id><m>" + "&amp;".repeat(60_000) + "</m></entry>")
                .collect(Collectors.joining("", "<feed>", "</feed>"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"xpath '/feed/entry'", "xml-items"})
    @Timeout(60)
    void thatAnAnswerWithManyEntityReferencesIsCollected(String items) throws Exception {
        try (EngineCase engineCase = EngineCase.of(testServer)) {
            engineCase.source().script(request -> Answer.xml(feed()));

            Ending ending = engineCase.run(PAGE.formatted(items));

            assertEquals(WorkerStatus.COMPLETED, ending.status(), ending.causes()::toString);
            assertEquals(List.of("1", "2", "3"), engineCase.positions("entities"));
            String stored = new String(engineCase.messages("entities").getFirst().contents().get("entry"),
                    StandardCharsets.UTF_8);
            assertEquals("&amp;".repeat(60_000), stored.substring(stored.indexOf("<m>") + 3, stored.indexOf("</m>")));
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"xpath '/feed/entry'", "xml-items"})
    @Timeout(60)
    void thatAnAnswerWithADoctypeIsStillRefused(String items) throws Exception {
        try (EngineCase engineCase = EngineCase.of(testServer)) {
            engineCase.source().script(request -> Answer.xml("<!DOCTYPE feed [<!ENTITY a \"aaaa\">"
                    + "<!ENTITY b \"&a;&a;&a;&a;\">]><feed><entry><id>&b;</id></entry></feed>"));

            Ending ending = engineCase.run(PAGE.formatted(items));

            assertEquals(WorkerStatus.FAILED, ending.status());
            assertEquals(List.of(), engineCase.positions("entities"));
        }
    }
}
