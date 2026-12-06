package io.descoped.dc.core;

import io.descoped.dc.api.plan.PlanException;
import io.descoped.dc.core.EngineCase.Ending;
import io.descoped.dc.core.EngineCase.Status;
import io.descoped.dc.test.server.TestServer;
import io.descoped.dc.test.server.TestServerExtension;
import io.descoped.dc.test.simulator.ScriptedSource.Answer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import javax.inject.Inject;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/*
 * Pins of what a value gives in a run: a whole number and a boolean as a query, a name, and a query, each a call
 * argument put into a text body, so the source sees its value exactly; a name nobody sets and a call of a function no
 * provider gives, which refuse the worker. The arguments of the call of a feed (section 5, C21, H2c) are pinned in
 * PaginationPinsTest.
 */
@ExtendWith(TestServerExtension.class)
class ValueRunPinsTest {

    static final String SPECIFICATION = """
            specification values "values" {
              topic "values"

              get list "https://source.test/items" {
                items jq '.items[]' key jq '.id' {
                  call send(v = %s)
                  store item
                }
              }

              post send(v) "https://source.test/send" {
                body text "[${v}]"
              }
            }
            """;

    @Inject
    TestServer testServer;

    EngineCase engineCase() {
        EngineCase engineCase = EngineCase.of(testServer);
        engineCase.source().script(request -> "/items".equals(request.path())
                ? Answer.json("""
                {"items": [{"id": "1", "n": 2.50}]}""") : Answer.json("{}"));
        return engineCase;
    }

    // a value keeps its type and is written into the text as its text: a whole number and a boolean as written, the
    // key of the item as its text, and a decimal of a query without trailing zeros
    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
            7          | 7
            -7         | -7
            true       | true
            key        | 1
            jq '.n'    | 2.5
            """)
    @Timeout(60)
    void thatAValueGivesItsText(String value, String text) throws Exception {
        try (EngineCase engineCase = engineCase()) {
            Ending ending = engineCase.run(SPECIFICATION.formatted(value));

            assertEquals(Status.COMPLETED, ending.status(), ending.causes()::toString);
            assertEquals("[" + text + "]", engineCase.source().requests().get(1).bodyText());
        }
    }

    // N5a: a name nobody sets refuses the worker, at the place that reads it. Nothing is asked
    @Test
    @Timeout(60)
    void thatANameNobodySetsRefusesTheWorker() {
        try (EngineCase engineCase = engineCase()) {
            String text = SPECIFICATION.formatted("nobody");
            PlanException refused = assertThrows(PlanException.class, () -> engineCase.start(text));

            assertTrue(refused.getMessage().contains("variable.unset list#0.0:arguments[v]"), refused::getMessage);
            assertTrue(refused.getMessage().contains("The value nobody is read by the argument v of the call of"
                    + " send"), refused::getMessage);
            assertEquals(List.of(), engineCase.source().lines());
        }
    }

    // a call of a function no provider gives refuses the worker, at the value that makes it; the message names the
    // call and the providers dc has, and nothing is asked
    @Test
    @Timeout(60)
    void thatACallOfAFunctionNoProviderGivesRefusesTheWorker() {
        try (EngineCase engineCase = engineCase()) {
            String text = SPECIFICATION.formatted("key").replace("body text \"[${v}]\"",
                    "body text \"[${sign.hmac(v)}]\"");
            PlanException refused = assertThrows(PlanException.class, () -> engineCase.start(text));

            assertTrue(refused.getMessage().contains("function.unknown send:body (value): The call sign.hmac names a"
                    + " provider of functions dc does not have: it has no provider"), refused::getMessage);
            assertEquals(List.of(), engineCase.source().lines());
        }
    }
}
