package io.descoped.dc.testkit;

import io.descoped.dc.core.executor.WorkerStatus;
import io.descoped.dc.testkit.simulator.ScriptedSource.Answer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/*
 * A run of a case reaches no real service by accident. What stands for the real service here is the test server under
 * the name localhost, which the case does not map: the system resolves it, and a request that left the case would show
 * in what the scripted source got. No name outside the machine is resolved.
 */
@Timeout(value = 60, unit = TimeUnit.SECONDS)
class RealServicesTest {

    // the case's scripted source's URL, with the host given
    static String at(SpecificationCase items, String host) {
        return items.sourceUrl().replace("://127.0.0.1:", "://" + host + ":");
    }

    static String specification(String url) {
        return """
                specification ITEMS "items" {
                  uses api 1, jq 1
                  topic "items"

                  get list "%s/items" {
                    items jq '.items[]' key jq '.id' {
                      store item
                    }
                  }
                }
                """.formatted(url);
    }

    SpecificationCase items() {
        SpecificationCase items = SpecificationCase.open();
        items.source().script(_ -> Answer.json("{\"items\": [{\"id\": \"1\"}]}"));
        return items;
    }

    @Test
    void thatAnOriginTheCaseDoesNotMapIsRefusedAndNothingIsSent() throws InterruptedException {
        try (SpecificationCase items = items()) {
            String origin = at(items, "localhost").replaceFirst("(://[^/]+).*", "$1");
            Ending ending = items.run(specification(at(items, "localhost")));

            assertEquals(WorkerStatus.FAILED, ending.status());
            String causes = ending.causes().toString();
            assertTrue(causes.contains("address.refused: " + origin + " may not be reached"), causes);
            assertTrue(causes.contains("scripted(\"" + origin + "\")"), causes);
            assertTrue(causes.contains("allowRealRequests()"), causes);
            assertEquals(List.of(), items.source().lines());
        }
    }

    @Test
    void thatARedirectToAnOriginTheCaseDoesNotMapIsRefused() throws InterruptedException {
        try (SpecificationCase items = items()) {
            items.source().script(_ -> Answer.text(302, ""));
            items.source().answerHeaders(_ -> Map.of("Location", "https://unmapped.invalid/items"));

            Ending ending = items.run(specification(SpecificationCase.ORIGIN));

            assertEquals(WorkerStatus.FAILED, ending.status());
            assertTrue(ending.causes().toString().contains("https://unmapped.invalid may not be reached"),
                    ending.causes()::toString);
            assertEquals(List.of("GET /items"), items.source().lines());
        }
    }

    @Test
    void thatACaseThatAllowsRealRequestsSendsToTheHostTheSystemResolves() throws InterruptedException {
        try (SpecificationCase items = items().allowRealRequests()) {
            items.run(specification(at(items, "localhost"))).assertCompleted();

            assertEquals(List.of("GET /items"), items.source().lines());
            assertEquals(List.of("1"), items.positions("items"));
        }
    }

    @Test
    void thatALoopbackAddressWrittenAsOneNeedsNoMapping() throws InterruptedException {
        try (SpecificationCase items = items()) {
            items.run(specification(at(items, "127.0.0.1"))).assertCompleted();

            assertEquals(List.of("GET /items"), items.source().lines());
        }
    }
}
