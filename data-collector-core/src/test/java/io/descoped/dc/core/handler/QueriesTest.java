package io.descoped.dc.core.handler;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.descoped.dc.api.Builders;
import io.descoped.dc.api.handler.QueryFeature;
import io.descoped.dc.api.node.JqPath;
import io.descoped.dc.api.node.XPath;
import io.descoped.dc.api.util.JsonParser;
import io.descoped.dc.test.plan.PlanSteps;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/*
 * The query handlers of today's engine, evaluated outside a run (moved from JqPathTest, XPathTest and GetTest). What a query
 * gives in a run is QueryPinsTest's and TextQueryPinsTest's, written as text.
 */
class QueriesTest {

    final String arrayJson = "{" +
            "  \"items\" : [ {" +
            "    \"id\" : \"672842230\"," +
            "    \"name\" : \"f1.txt\"," +
            "    \"path\" : \"/Home/moveitapi/f1.txt\"," +
            "    \"size\" : 6," +
            "    \"uploadStamp\" : \"2020-05-18T15:33:43\"," +
            "    \"isNew\" : false" +
            "  }, {" +
            "    \"id\" : \"672685495\"," +
            "    \"name\" : \"f2.txt\"," +
            "    \"path\" : \"/Home/moveitapi/f2.txt\"," +
            "    \"size\" : 6," +
            "    \"uploadStamp\" : \"2020-05-18T15:33:43\"," +
            "    \"isNew\" : false" +
            "  }, {" +
            "    \"id\" : \"672891964\"," +
            "    \"name\" : \"f3.txt\"," +
            "    \"path\" : \"/Home/moveitapi/f3.txt\"," +
            "    \"size\" : 6," +
            "    \"uploadStamp\" : \"2020-05-18T15:33:43\"," +
            "    \"isNew\" : false" +
            "  }, {" +
            "    \"id\" : \"672867641\"," +
            "    \"name\" : \"f4.txt\"," +
            "    \"path\" : \"/Home/moveitapi/f4.txt\"," +
            "    \"size\" : 6," +
            "    \"uploadStamp\" : \"2020-05-18T15:33:43\"," +
            "    \"isNew\" : false" +
            "  }, {" +
            "    \"id\" : \"672835987\"," +
            "    \"name\" : \"f5.txt\"," +
            "    \"path\" : \"/Home/moveitapi/f5.txt\"," +
            "    \"size\" : 6," +
            "    \"uploadStamp\" : \"2020-05-18T15:33:43\"," +
            "    \"isNew\" : false" +
            "  }, {" +
            "    \"id\" : \"674865097\"," +
            "    \"name\" : \"file10.txt\"," +
            "    \"path\" : \"/Home/moveitapi/file10.txt\"," +
            "    \"size\" : 11," +
            "    \"uploadStamp\" : \"2020-05-26T13:13:32\"," +
            "    \"isNew\" : false" +
            "  }, {" +
            "    \"id\" : \"674956361\"," +
            "    \"name\" : \"file11.txt\"," +
            "    \"path\" : \"/Home/moveitapi/file11.txt\"," +
            "    \"size\" : 11," +
            "    \"uploadStamp\" : \"2020-05-26T13:13:56\"," +
            "    \"isNew\" : false" +
            "  }, {" +
            "    \"id\" : \"674879724\"," +
            "    \"name\" : \"file12.txt\"," +
            "    \"path\" : \"/Home/moveitapi/file12.txt\"," +
            "    \"size\" : 11," +
            "    \"uploadStamp\" : \"2020-05-26T13:43:17\"," +
            "    \"isNew\" : false" +
            "  }, {" +
            "    \"id\" : \"675007871\"," +
            "    \"name\" : \"file13.txt\"," +
            "    \"path\" : \"/Home/moveitapi/file13.txt\"," +
            "    \"size\" : 11," +
            "    \"uploadStamp\" : \"2020-05-26T17:14:59\"," +
            "    \"isNew\" : false" +
            "  }, {" +
            "    \"id\" : \"674561079\"," +
            "    \"name\" : \"foo1.txt\"," +
            "    \"path\" : \"/Home/moveitapi/foo1.txt\"," +
            "    \"size\" : 5," +
            "    \"uploadStamp\" : \"2020-05-25T14:41:19\"," +
            "    \"isNew\" : false" +
            "  }, {" +
            "    \"id\" : \"674932103\"," +
            "    \"name\" : \"foo3.txt\"," +
            "    \"path\" : \"/Home/moveitapi/foo3.txt\"," +
            "    \"size\" : 5," +
            "    \"uploadStamp\" : \"2020-05-26T13:10:45\"," +
            "    \"isNew\" : false" +
            "  } ]," +
            "  \"paging\" : {" +
            "    \"page\" : 1," +
            "    \"perPage\" : 25," +
            "    \"totalItems\" : 11," +
            "    \"totalPages\" : 1" +
            "  }," +
            "  \"sorting\" : [ {" +
            "    \"sortField\" : \"path\"," +
            "    \"sortDirection\" : \"asc\"" +
            "  } ]" +
            "}";
    String json404withResponseError = "{" +
            "  \"kode\": \"SP-002\"," +
            "  \"melding\": \"identifikator har ugyldig format. Forventet en personidentifikator på 11 siffer\"," +
            "  \"korrelasjonsid\": \"b0e88d88ab83b3cd417d2ee88a696afb\" " +
            "}";
    String nodeJson = "{" +
            "    \"id\" : \"672842230\"," +
            "    \"name\" : \"f1.txt\"," +
            "    \"path\" : \"/Home/moveitapi/f1.txt\"," +
            "    \"size\" : 6," +
            "    \"uploadStamp\" : \"2020-05-18T15:33:43\"," +
            "    \"isNew\" : false" +
            "  }";

    String xml404withResponseError = "<?xml version='1.0' encoding='UTF-8'?>" +
            "<feil xmlns=\"urn:no:skatteetaten:datasamarbeid:feil:v1\">" +
            "    <kode>SM-002</kode>" +
            "    <melding>Fant ikke noen skattemelding for gitt år og personidentifikator</melding>" +
            "    <korrelasjonsid>b0e88d88ab83b3cd417d2ee88a696afb</korrelasjonsid>" +
            "</feil>";

    @Test
    void testQueryList() {
        JqPath jqPath = Builders.jqpath(".items[]").build();
        QueryFeature jq = Queries.from(PlanSteps.of(jqPath));
        List<?> itemNode = jq.evaluateList(arrayJson);
        assertFalse(itemNode.isEmpty(), "result is empty");
        assertTrue(itemNode.size() > 1, "result is not >1");
        itemNode.forEach(n -> System.out.printf("%s%n", n));
    }

    @Test
    void testQueryObject() {
        JqPath jqPath = Builders.jqpath(".id").build();
        QueryFeature jq = Queries.from(PlanSteps.of(jqPath));
        JsonNode itemNode = (JsonNode) jq.evaluateObject(nodeJson);
        assertEquals("672842230", itemNode.textValue());
    }

    @Test
    void testQueryObjectOnParsedDocument() throws JsonProcessingException {
        ObjectNode document = (ObjectNode) JsonParser.createJsonParser().mapper().readTree(nodeJson);
        QueryFeature jq = Queries.from(PlanSteps.of(Builders.jqpath(".name").build()));
        JsonNode itemNode = (JsonNode) jq.evaluateObject(document);
        assertEquals("f1.txt", itemNode.textValue());
    }

    @Test
    void testQueryStringLiteral() {
        JqPath jqPath = Builders.jqpath(".kode").build();
        QueryFeature jq = Queries.from(PlanSteps.of(jqPath));
        String result = jq.evaluateStringLiteral(json404withResponseError);
        assertEquals("SP-002", result);
    }

    @Test
    void testIllegalQueryStringLiteralReturnNull() {
        JqPath jqPath = Builders.jqpath(".").build();
        QueryFeature jq = Queries.from(PlanSteps.of(jqPath));
        String result = jq.evaluateStringLiteral(json404withResponseError);
        assertNull(result);
    }

    @Test
    void testXml404withResponseError() {
        XPath xPath = Builders.xpath("/feil/kode").build();
        QueryFeature qf = Queries.from(PlanSteps.of(xPath));
        String result = qf.evaluateStringLiteral(xml404withResponseError);
        assertEquals("SM-002", result);
    }

    // a feed of three entries
    static final String FEED = """
            <?xml version="1.0"?>
            <feed>
                <entry>
                    <id>1</id>
                </entry>
                <entry>
                    <id>2</id>
                </entry>
                <entry>
                    <id>3</id>
                </entry>
            </feed>""";

    @Test
    void thatXpathReturnsList() {
        List<?> list = Queries.from(PlanSteps.of(Builders.xpath("/feed/entry").build())).evaluateList(FEED.getBytes());

        assertEquals(3, list.size());
    }

    @Test
    void thatXpathReturnsItem() {
        List<?> list = Queries.from(PlanSteps.of(Builders.xpath("/feed/entry").build())).evaluateList(FEED.getBytes());
        QueryFeature id = Queries.from(PlanSteps.of(Builders.xpath("/entry/id").build()));
        List<String> positionsList = list.stream().map(id::evaluateStringLiteral).toList();

        assertEquals(List.of("1", "2", "3"), positionsList);
    }
}
