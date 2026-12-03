package io.descoped.dc.api;

import io.descoped.dc.api.http.HttpStatus;
import io.descoped.dc.api.node.Delete;
import io.descoped.dc.api.node.HttpStatusValidation;
import io.descoped.dc.api.node.JqPath;
import io.descoped.dc.api.node.Post;
import io.descoped.dc.api.node.Put;
import io.descoped.dc.api.node.XPath;
import io.descoped.dc.api.node.builder.DeleteBuilder;
import io.descoped.dc.api.node.builder.HttpStatusValidationBuilder;
import io.descoped.dc.api.node.builder.JqPathBuilder;
import io.descoped.dc.api.node.builder.PostBuilder;
import io.descoped.dc.api.node.builder.PutBuilder;
import io.descoped.dc.api.node.builder.XPathBuilder;
import io.descoped.dc.api.util.JsonParser;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static io.descoped.dc.api.Builders.context;
import static io.descoped.dc.api.Builders.delete;
import static io.descoped.dc.api.Builders.get;
import static io.descoped.dc.api.Builders.jqpath;
import static io.descoped.dc.api.Builders.post;
import static io.descoped.dc.api.Builders.put;
import static io.descoped.dc.api.Builders.status;
import static io.descoped.dc.api.Builders.xpath;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/*
 * What a specification written to JSON and read back keeps, and what reading one leaves behind (plan row 0.6: A1, A2,
 * A7, A8).
 */
class SpecificationReadTest {

    static final String URL = "https://api.example.test/things";

    // A2: the request headers of a Post, a Put and a Delete were written and never read
    @Test
    void thatAPostKeepsItsRequestHeaders() {
        PostBuilder post = post("create").url(URL).header("Accept", "application/json").header("X-Attempt", "1");

        PostBuilder read = Specification.deserialize(post.serialize(), PostBuilder.class);

        assertEquals(post.<Post>build(), read.<Post>build());
        assertTrue(read.serialize().contains("\"Accept\""), read.serialize());
    }

    @Test
    void thatAPutKeepsItsRequestHeaders() {
        PutBuilder put = put("replace").url(URL).header("If-Match", "\"v1\"");

        assertEquals(put.<Put>build(), Specification.deserialize(put.serialize(), PutBuilder.class).<Put>build());
    }

    @Test
    void thatADeleteKeepsItsRequestHeaders() {
        DeleteBuilder delete = delete("remove").url(URL).header("Authorization", "Bearer ${accessToken}");

        assertEquals(delete.<Delete>build(), Specification.deserialize(delete.serialize(), DeleteBuilder.class).<Delete>build());
    }

    // A1: every read registered a module on the mapper every parser shares, so it grew with every task
    @Test
    void thatReadingASpecificationLeavesTheSharedMapperAsItWas() {
        String source = post("create").url(URL).serialize();
        Specification.deserialize(source, PostBuilder.class);
        Set<Object> before = Set.copyOf(JsonParser.createYamlParser().mapper().getRegisteredModuleIds());

        Specification.deserialize(source, PostBuilder.class);
        Specification.deserialize(source, PostBuilder.class);

        assertEquals(before, JsonParser.createYamlParser().mapper().getRegisteredModuleIds());
    }

    // A7: two codes are a list of two codes; a range has its own name
    @Test
    void thatTwoCodesAreAListAndARangeHasItsOwnName() {
        HttpStatusValidationBuilder list = status().success(204, 404);
        HttpStatusValidationBuilder range = status().successRange(204, 404);

        assertEquals(status().success(204).success(404).<HttpStatusValidation>build(), list.<HttpStatusValidation>build());
        HttpStatusValidationBuilder known = status();
        HttpStatus.range(204, 404).forEach(code -> known.success(code.code()));
        assertEquals(known.<HttpStatusValidation>build(), range.<HttpStatusValidation>build());
        assertTrue(HttpStatus.range(204, 404).size() > 2, "the range holds the known codes between");

        assertEquals(status().fail(400).fail(500).<HttpStatusValidation>build(), status().fail(400, 500).<HttpStatusValidation>build());
        assertEquals(List.of(500, 501, 502, 503, 504, 505), HttpStatus.range(500, 599).stream().map(HttpStatus::code).toList());
    }

    // a number as a global state value was read as null, which the build then failed on without a message
    @Test
    void thatAGlobalStateValueThatIsNotTextIsRefused() {
        String source = Specification.start("id", "name", "list")
                .configure(context().topic("topic").globalState("MAX_NUMBER_OF_ITERATIONS", "499"))
                .function(get("list").url(URL))
                .serialize();
        assertEquals("499", Specification.deserialize(source).end().flowContext().globalState().get("MAX_NUMBER_OF_ITERATIONS"));

        String number = source.replace("\"499\"", "499");
        assertNotEquals(source, number);
        Throwable refused = assertThrows(RuntimeException.class, () -> Specification.deserialize(number));
        String messages = Stream.iterate(refused, Objects::nonNull, Throwable::getCause)
                .map(Throwable::getMessage).collect(Collectors.joining(" / "));
        assertTrue(messages.contains("The value of a global state key is text: MAX_NUMBER_OF_ITERATIONS"), messages);
    }

    // a query's bindings are written as an object of name to variable, in order, and read back, in JSON and in YAML;
    // a query without bindings writes none, and reads as having none
    @Test
    void thatAQuerysBindingsRoundTrip() {
        JqPathBuilder jq = jqpath(".items[] | select(.path == $root and .size > $min) | .id").bind("root", "rootFolder").bind("min");
        XPathBuilder xml = xpath("/feed/entry[@id = $id]").bind("id");

        String json = jq.serialize();
        assertTrue(json.contains("\"bindings\" : {\n    \"root\" : \"rootFolder\",\n    \"min\" : \"min\"\n  }"), json);
        assertEquals(jq.<JqPath>build(), Specification.deserialize(json, JqPathBuilder.class).<JqPath>build());
        assertEquals(jq.<JqPath>build(), Specification.deserialize(jq.serializeAsYaml(), JqPathBuilder.class).<JqPath>build());
        assertEquals(xml.<XPath>build(), Specification.deserialize(xml.serialize(), XPathBuilder.class).<XPath>build());
        assertEquals(List.of("root", "min"), List.copyOf(Specification.deserialize(json, JqPathBuilder.class)
                .<JqPath>build().bindings().keySet()));

        String none = jqpath(".id").serialize();
        assertFalse(none.contains("bindings"), none);
        assertEquals(Map.of(), Specification.deserialize(none, JqPathBuilder.class).<JqPath>build().bindings());
        assertFalse(xpath("/id").serialize().contains("bindings"));
    }

    @Test
    void thatABindingToAValueThatIsNotANameIsRefused() {
        String json = jqpath(".a == $b").bind("b").serialize().replace("\"b\" : \"b\"", "\"b\" : 1");
        Throwable refused = assertThrows(RuntimeException.class, () -> Specification.deserialize(json, JqPathBuilder.class));
        String messages = Stream.iterate(refused, Objects::nonNull, Throwable::getCause)
                .map(Throwable::getMessage).collect(Collectors.joining(" / "));
        assertTrue(messages.contains("The variable of a query's binding is a name: b"), messages);
    }

    @Test
    void thatBindingsThatAreNotAnObjectAreRefused() {
        String json = jqpath(".a").serialize().replace("\"expression\"", "\"bindings\" : [ \"b\" ], \"expression\"");
        Throwable refused = assertThrows(RuntimeException.class, () -> Specification.deserialize(json, JqPathBuilder.class));
        String messages = Stream.iterate(refused, Objects::nonNull, Throwable::getCause)
                .map(Throwable::getMessage).collect(Collectors.joining(" / "));
        assertTrue(messages.contains("The bindings of a query are an object"), messages);
    }

    // A8: a code that is not known has no status, and asking does not throw
    @Test
    void thatACodeThatIsNotKnownHasNoStatus() {
        assertEquals(HttpStatus.valueOf(404), HttpStatus.find(404).orElseThrow());
        assertTrue(HttpStatus.find(429).isEmpty());
    }
}
