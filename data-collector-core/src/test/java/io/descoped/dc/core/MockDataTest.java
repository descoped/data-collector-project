package io.descoped.dc.core;

import io.descoped.dc.api.Builders;
import io.descoped.dc.api.handler.DocumentParserFeature;
import io.descoped.dc.api.handler.Tuple;
import io.descoped.dc.api.http.Client;
import io.descoped.dc.api.http.Request;
import io.descoped.dc.api.http.Response;
import io.descoped.dc.api.node.XPath;
import io.descoped.dc.core.handler.Queries;
import io.descoped.dc.test.plan.PlanSteps;
import io.descoped.dc.test.server.TestServer;
import io.descoped.dc.test.server.TestServerExtension;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import javax.inject.Inject;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

@ExtendWith(TestServerExtension.class)
class MockDataTest {

    @Inject
    TestServer server;

    Response get(String url) {
        return Client.newClient().send(Request.newRequestBuilder()
                .url(server.testURL(url))
                .header("Accept", "application/xml")
                .GET()
                .build());
    }

    @Test
    void thatAcceptXmlContent() {
        Response response = get("/api/events?position=1&pageSize=10");

        DocumentParserFeature parser = Queries.parserFor(XPath.class);
        List<?> itemList = Queries.from(PlanSteps.of(Builders.xpath("/feed/entry").build())).evaluateList(response.body());

        Map<String, String> expectedPositionsMap = itemList.stream()
                .map(item -> {
                    String pos = Queries.from(PlanSteps.of((Builders.xpath("/entry/id").build()))).evaluateStringLiteral(item);
                    return new Tuple<>(pos, new String(parser.serialize(item)));
                })
                .collect(Collectors.toMap(Tuple::getKey, Tuple::getValue));

        for (Map.Entry<String, String> entry : expectedPositionsMap.entrySet()) {
            System.out.printf("Expected-position:\t%s: \t\t\t\t\t\t\t\t\t\t\t%s%n", entry.getKey(), entry.getValue());

            String eventPosition = Queries.from(PlanSteps.of(Builders.xpath("/entry/event-id").build())).evaluateStringLiteral(entry.getValue().getBytes());

            Response eventResponse = get("/api/events/" + eventPosition + "?type=event");
            System.out.printf("Event-position: \t%s:  \t\t%s%n", eventPosition, new String(eventResponse.body()));
        }
    }
}
