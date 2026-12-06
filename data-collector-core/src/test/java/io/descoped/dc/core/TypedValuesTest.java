package io.descoped.dc.core;

import io.descoped.dc.core.executor.DryRun;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * Values with types: a literal of the text, a jq result, an XPath result, a regex match and an expression in a query
 * each keep the type they have, in a call argument and an item's {@code var} line, and a value
 * that is not text is written into a text as its decimal text, {@code true} or {@code false}. Each kind is tried on a
 * page with a dry run, which tells the values with their types, as the engine reads them in a run.
 */
class TypedValuesTest {

    static final String JSON = """
            {"items": [{"id": "a", "count": 1}, {"id": "b", "count": 2}],
             "whole": 5, "decimal": 1.5, "wholeDecimal": 2.0, "yes": true, "text": "5", "nothing": null,
             "object": {"a": 1}, "array": [1, 2]}""";

    static final String JQ_PAGE = """
            specification TYPES "values with types" {
              topic "types"
              parameter perPage = 5
              parameter below   = -1
              parameter flag    = true
              parameter wanted  = 2

              get page "https://source.test/items?size=${perPage}&below=${below}&flag=${flag}" {
                items jq '.items[]' key jq '.id' {
                  var count = jq '.count'
                  store item
                  call doc(count = ${count}, plus = jq '.count' as c | ${c + 1}, id = jq '.id')
                }
                call values(
                  whole = jq '.whole',
                  decimal = jq '.decimal',
                  wholeDecimal = jq '.wholeDecimal',
                  yes = jq '.yes',
                  text = jq '.text',
                  nothing = jq '.nothing',
                  object = jq '.object',
                  array = jq '.array',
                  plus = jq '.whole' as n | ${n + 1},
                  sum = ${perPage + below},
                  sizeValue = ${perPage},
                  flagValue = ${flag},
                  found = jq '.items[] | select(.count == $limit) | .id' with { limit = wanted },
                  digits = jq '.whole' | regex '[0-9]+'
                )
              }

              get doc(count, plus, id) "https://source.test/doc?count=${count}" {
                store doc
              }

              get values(whole, decimal, wholeDecimal, yes, text, nothing, object, array, plus, sum, sizeValue, flagValue, found, digits) "https://source.test/values" {
              }
            }
            """;

    static final String XML_PAGE = """
            specification TYPES "values with types" {
              topic "types"

              get feed "https://source.test/feed" {
                items xpath '/feed/entry' key xpath '/entry/id' {
                  store entry
                }
                call values(
                  sequence = xpath '/feed/sequence',
                  plus = xpath '/feed/sequence' as s | ${cast.toLong(s) + 1},
                  joined = xpath '/feed/sequence' as s | ${s + 1},
                  digits = xpath '/feed/sequence' | regex '[0-9]+'
                )
              }

              get values(sequence, plus, joined, digits) "https://source.test/values" {
              }
            }
            """;

    // the arguments of the call of the page's values
    static Map<String, Object> values(DryRun.Result result) {
        return result.calls().getFirst().arguments();
    }

    static DryRun.Result dryRun(String text, String function, String contentType, String body) {
        return DryRun.run(TextModels.read(text), function, new DryRun.SavedResponse(200,
                Map.of("Content-Type", List.of(contentType)), body.getBytes(StandardCharsets.UTF_8)), Map.of(), Map.of(), Map.of());
    }

    // a whole number and a boolean of the text are a Long and a Boolean, written into the URL as 5, -1 and true; an
    // expression of them keeps the type it gives
    @Test
    @Timeout(60)
    void thatALiteralIsANumberOrABoolean() {
        DryRun.Result result = dryRun(JQ_PAGE, "page", "application/json", JSON);

        assertEquals("https://source.test/items?size=5&below=-1&flag=true", result.request().url());
        assertEquals(5L, values(result).get("sizeValue"));
        assertEquals(Boolean.TRUE, values(result).get("flagValue"));
        assertEquals(4L, values(result).get("sum"));
    }

    // jq: a whole number is a Long, also one written 2.0; any other number a BigDecimal; a boolean a Boolean; a string
    // a String; null, an object and an array null
    @Test
    @Timeout(60)
    void thatAJqResultKeepsItsType() {
        Map<String, Object> next = values(dryRun(JQ_PAGE, "page", "application/json", JSON));

        assertEquals(5L, next.get("whole"));
        assertEquals(new BigDecimal("1.5"), next.get("decimal"));
        assertEquals(2L, next.get("wholeDecimal"));
        assertEquals(Boolean.TRUE, next.get("yes"));
        assertEquals("5", next.get("text"));
        assertNull(next.get("nothing"));
        assertNull(next.get("object"));
        assertNull(next.get("array"));
    }

    // an expression after as reads the input with its type and gives its value with its type: 5 + 1 is 6
    @Test
    @Timeout(60)
    void thatAnExpressionInAQueryKeepsItsType() {
        assertEquals(6L, values(dryRun(JQ_PAGE, "page", "application/json", JSON)).get("plus"));
    }

    // a binding gives jq the variable with its type: the number 2 finds the item whose count is 2
    @Test
    @Timeout(60)
    void thatABindingGivesJqANumber() {
        assertEquals("b", values(dryRun(JQ_PAGE, "page", "application/json", JSON)).get("found"));
    }

    // a regex reads the text of its input: the number 5 is the text 5
    @Test
    @Timeout(60)
    void thatARegexReadsTheTextOfANumber() {
        assertEquals("5", values(dryRun(JQ_PAGE, "page", "application/json", JSON)).get("digits"));
    }

    // an item's var line and a call's arguments keep their types; the URL of the call writes the number as 2
    @Test
    @Timeout(60)
    void thatAnItemVariableAndACallArgumentKeepTheirTypes() {
        DryRun.Result result = dryRun(JQ_PAGE, "page", "application/json", JSON);

        DryRun.ReportedCall call = result.items().get(1).calls().getFirst();
        Map<String, Object> arguments = new LinkedHashMap<>();
        arguments.put("count", 2L);
        arguments.put("plus", 3L);
        arguments.put("id", "b");
        assertEquals(arguments, call.arguments());
        assertEquals("https://source.test/doc?count=2", call.request().url());
    }

    // XPath and a regex give text; an expression reads it as text, so cast reads it as a number and + joins two texts
    @Test
    @Timeout(60)
    void thatXPathGivesText() {
        Map<String, Object> next = values(dryRun(XML_PAGE, "feed", "application/xml", """
                <feed><sequence>5</sequence><entry><id>1</id></entry></feed>"""));

        assertEquals("5", next.get("sequence"));
        assertEquals(6L, next.get("plus"));
        assertEquals("51", next.get("joined"));
        assertEquals("5", next.get("digits"));
    }
}
