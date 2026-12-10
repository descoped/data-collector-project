package io.descoped.dc.core;

import io.descoped.dc.core.executor.WorkerStatus;
import io.descoped.dc.test.server.TestServer;
import io.descoped.dc.test.server.TestServerExtension;
import io.descoped.dc.testkit.simulator.ScriptedSource.Answer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.extension.ExtendWith;

import javax.inject.Inject;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

/*
 * What a query of a text gives (G10), written as text (EngineCase): a regular expression after a jq query matches the text the jq query
 * gave, and gives the first match, or null when nothing matches; an XPath query reads a document with a default
 * namespace by the names without a prefix.
 */
@ExtendWith(TestServerExtension.class)
class TextQueryPinsTest {

    @Inject
    TestServer testServer;

    // page 1's link has position=42 between other parameters: the next page is asked for at 42. Page 42's link has
    // no position: the regular expression gives null, so the feed ends
    @Test
    @Timeout(120)
    void thatARegexGivesTheFirstMatchOfTheTextItIsGivenOrNull() throws Exception {
        try (EngineCase engineCase = EngineCase.of(testServer)) {
            engineCase.source().script(request -> Answer.json("1".equals(request.query("position"))
                    ? """
                    {"link": "http://example.com/events?position=42&pageSize=10&position=43", "items": [{"id": "1"}]}"""
                    : """
                    {"link": "http://example.com/events", "items": [{"id": "42"}]}"""));
            assertEquals(WorkerStatus.COMPLETED, engineCase.run("""
                    specification QUERIES "regex" {
                      uses api 1, jq 1, regex 1
                      topic "queries"
                      parameter nextPage = "1"

                      feed loop "https://source.test/events?position=${from}" {
                        start from = "${nextPage}"
                        items jq '.items[]' key jq '.id' {
                          store item
                        }
                        next from = jq '.link' | regex '(?<=[?&]position=)[^&]*'
                      }
                    }
                    """).status());

            assertEquals(List.of("GET /events?position=1", "GET /events?position=42"), engineCase.source().lines());
            assertEquals(List.of("1", "42"), engineCase.positions("queries"));
        }
    }

    // an XPath query finds the element of a document with a default namespace by its name alone (the error document
    // of SKE)
    @Test
    @Timeout(120)
    void thatAnXPathQueryFindsAnElementOfADocumentWithADefaultNamespaceByItsName() throws Exception {
        try (EngineCase engineCase = EngineCase.of(testServer)) {
            engineCase.source().script(request -> "/feil".equals(request.path())
                    ? Answer.xml("""
                    <?xml version='1.0' encoding='UTF-8'?>
                    <feil xmlns="urn:no:skatteetaten:datasamarbeid:feil:v1">
                        <kode>SM-002</kode>
                        <melding>Fant ikke noen skattemelding for gitt år og personidentifikator</melding>
                    </feil>""")
                    : Answer.json("{}"));
            assertEquals(WorkerStatus.COMPLETED, engineCase.run("""
                    specification QUERIES "namespace" {
                      uses api 1, xpath 1
                      topic "queries"

                      get error "https://source.test/feil" {
                        call send(code = xpath '/feil/kode')
                      }

                      post send(code) "https://source.test/send" {
                        body text "[${code}]"
                      }
                    }
                    """).status());

            assertEquals(List.of("GET /feil", "POST /send"), engineCase.source().lines());
            assertEquals("[SM-002]", engineCase.source().requests().get(1).bodyText());
        }
    }
}
