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
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import javax.inject.Inject;
import java.util.List;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/*
 * Pins of what a query gives (inventory group G): jq, XPath and regex, with bindings and a pipeline into an
 * expression, as a value (a call argument, here put into a text body so the source sees it exactly), as a position
 * (an item's key) and as stored content (the items a split gives). A value that is null fails the step that writes it
 * into a text (D13), before its request, so the source sees only the page.
 */
@ExtendWith(TestServerExtension.class)
class QueryPinsTest {

    static final String TOPIC = "queries";
    static final String PAGE = "GET /items";
    static final String SEND = "POST /send";
    static final String NULL_IN_TEXT = "EvaluationException: The expression ${v} in text is null: a null cannot be written into a text";
    static final String JQ_KEY = "jq '.id'";

    // a page of one JSON item; each item sends the value of the query to the source as the body of a POST
    static final String JSON_SPECIFICATION = """
            specification queries "queries" {
              topic "queries"
              parameter want = "b"
              parameter none = ${null}

              get list "https://source.test/items" {
                items jq '.items[]' key %s {
                  call send(v = %s)
                  store item
                }
              }

              post send(v) "https://source.test/send" {
                body text "[${v}]"
              }
            }
            """;

    static final String JSON_PAGE = """
            {"items": [{"id": "1", "n": null, "num": 42, "obj": {"a": 1}, "arr": ["x", "y"], "b": true, "f": 1.50,
                        "s": "xabc 12 id=34 abc", "v": [{"k": "a", "x": "A"}, {"k": "b", "x": "B"}]}]}""";

    // the same with a page of one XML item
    static final String XML_SPECIFICATION = """
            specification queries "queries" {
              topic "queries"
              parameter want = "b"
              parameter none = ${null}

              get list "https://source.test/items" {
                items xpath '/feed/entry' key xpath '/entry/id' {
                  call send(v = %s)
                  store item
                }
              }

              post send(v) "https://source.test/send" {
                body text "[${v}]"
              }
            }
            """;

    static final String XML_PAGE = """
            <feed><entry a="A1"><id>1</id><t>text <b>bold</b> tail</t><e/><v k="a">A</v><v k="b">B</v></entry></feed>""";

    @Inject
    TestServer testServer;

    EngineCase engineCase(Answer page) {
        EngineCase engineCase = EngineCase.of(testServer);
        engineCase.source().script(request -> "/items".equals(request.path()) ? page : Answer.json("{}"));
        return engineCase;
    }

    // the run sent the value as the body, [value], or failed before it with the failure given
    static void assertValue(EngineCase engineCase, Ending ending, String body, String failure) {
        if (failure == null) {
            assertEquals(Status.COMPLETED, ending.status(), ending.causes()::toString);
            List<Received> requests = engineCase.source().requests();
            assertEquals(List.of(PAGE, SEND), engineCase.source().lines());
            assertEquals("[" + body + "]", requests.get(1).bodyText());
        } else {
            assertEquals(Status.FAILED, ending.status());
            assertTrue(ending.causes().getFirst().startsWith(failure), ending.causes()::toString);
            assertEquals(List.of(PAGE), engineCase.source().lines());
        }
    }

    // G8, G10, G11, G13: jq as a value is a number, a string or a boolean, with its type, the first of several
    // results, written into the text as its text (a number in decimal, 1.50 as 1.5, a boolean true); nothing, null, an
    // object or an array is null, which fails the text. regex gives group 0 of its first match, or null. `q as n |
    // ${e}` gives n the value of q with its type: n + 1 adds, and 1.5 * 2 is written 3. A binding gives the query the
    // run's value
    static Stream<Arguments> jqValues() {
        return Stream.of(
                Arguments.of("jq '.num'", "42", null),
                Arguments.of("jq '.f'", "1.5", null),
                Arguments.of("jq '.arr[]'", "x", null),
                Arguments.of("jq '.s'", "xabc 12 id=34 abc", null),
                Arguments.of("jq '.nope'", null, NULL_IN_TEXT),
                Arguments.of("jq '.n'", null, NULL_IN_TEXT),
                Arguments.of("jq '.obj'", null, NULL_IN_TEXT),
                Arguments.of("jq '.b'", "true", null),
                Arguments.of("jq '.arr'", null, NULL_IN_TEXT),
                Arguments.of("jq '.s' | regex 'zz'", null, NULL_IN_TEXT),
                Arguments.of("jq '.s' | regex 'a(b)c'", "abc", null),
                Arguments.of("jq '.s' | regex '[0-9]'", "1", null),
                Arguments.of("jq '.s' | regex '(?<=id=)[0-9]+'", "34", null),
                Arguments.of("jq '.num' as n | ${n + 1}", "43", null),
                Arguments.of("jq '.f' as n | ${n * 2}", "3", null),
                Arguments.of("jq '.b' as b | ${b ? 'yes' : 'no'}", "yes", null),
                Arguments.of("jq '.num' as n | ${cast.toLong(n) + 1}", "43", null),
                Arguments.of("jq '.v[] | select(.k == $w) | .x' with { w = want }", "B", null),
                Arguments.of("jq '$w' with { w = none }", null, NULL_IN_TEXT));
    }

    @ParameterizedTest
    @MethodSource("jqValues")
    @Timeout(60)
    void thatAJqQueryGivesTheTextOfItsFirstScalarResult(String query, String body, String failure) throws Exception {
        try (EngineCase engineCase = engineCase(Answer.json(JSON_PAGE))) {
            Ending ending = engineCase.run(JSON_SPECIFICATION.formatted(JQ_KEY, query));
            assertValue(engineCase, ending, body, failure);
        }
    }

    // G9, X28, section 5 (bindings on an XPath query): XPath as a value is an element's text content (the text of
    // its children joined, as written), a text node's or an attribute's value, the first of several nodes; an empty
    // element is the empty text. A path that finds nothing fails the step, where jq would give null, and so does an
    // expression that is not a node set, such as count(). A binding of a variable that is null fails the query
    static Stream<Arguments> xpathValues() {
        return Stream.of(
                Arguments.of("xpath '/entry/@a'", "A1", null),
                Arguments.of("xpath '/entry/t'", "text bold tail", null),
                Arguments.of("xpath '/entry/t/text()'", "text ", null),
                Arguments.of("xpath '/entry/e'", "", null),
                Arguments.of("xpath '/entry/v'", "A", null),
                Arguments.of("xpath '/entry/v[@k=$want]' with { want }", "B", null),
                Arguments.of("xpath '/entry/nope'", null, "IllegalArgumentException: XPath expression /entry/nope returned null"),
                Arguments.of("xpath 'count(/entry/id)'", null, "IllegalArgumentException: XPath expression count(/entry/id) could not be evaluated"),
                Arguments.of("xpath '/entry/v[@k=$none]' with { none }", null,
                        "QueryException: The binding $none of the XPath query is the variable none, which is null: XPath has no null"));
    }

    @ParameterizedTest
    @MethodSource("xpathValues")
    @Tag("odd")
    @Timeout(60)
    void thatAnXPathQueryGivesTheTextOfItsFirstNode(String query, String body, String failure) throws Exception {
        try (EngineCase engineCase = engineCase(Answer.xml(XML_PAGE))) {
            Ending ending = engineCase.run(XML_SPECIFICATION.formatted(query));
            assertValue(engineCase, ending, body, failure);
        }
    }

    // A16, A19, G8: a key is the text of its query's first result, so a number is its decimal text (1.50 is 1.5), a
    // boolean true, and the first of several is the position; a key that is null fails the run at the store, with a
    // NullPointerException of the position, and nothing is published
    static Stream<Arguments> keys() {
        return Stream.of(
                Arguments.of("jq '.num'", "42"),
                Arguments.of("jq '.f'", "1.5"),
                Arguments.of("jq '.arr[]'", "x"),
                Arguments.of("jq '.b'", "true"),
                Arguments.of("jq '.n'", null));
    }

    @ParameterizedTest
    @MethodSource("keys")
    @Timeout(60)
    void thatAKeyIsTheTextOfItsFirstResult(String key, String position) throws Exception {
        try (EngineCase engineCase = engineCase(Answer.json(JSON_PAGE))) {
            Ending ending = engineCase.run(JSON_SPECIFICATION.formatted(key, "jq '.id'"));

            if (position == null) {
                assertEquals(Status.FAILED, ending.status());
                assertEquals(List.of("NullPointerException: position"), ending.causes());
                assertEquals(List.of(), engineCase.positions(TOPIC));
            } else {
                assertEquals(Status.COMPLETED, ending.status(), ending.causes()::toString);
                assertEquals(List.of(position), engineCase.positions(TOPIC));
            }
        }
    }

    // A4, G8: a split that gives scalars makes an item of each; it is stored as its JSON (a string with its quotes),
    // and its key, the item itself, is its text
    @Test
    @Timeout(60)
    void thatASplitIntoScalarsStoresEachAsItsJson() throws Exception {
        try (EngineCase engineCase = engineCase(Answer.json("""
                {"items": [1, "two", 2.50]}"""))) {
            Ending ending = engineCase.run(JSON_SPECIFICATION.formatted("jq '.'", "jq '.'"));

            assertEquals(Status.COMPLETED, ending.status(), ending.causes()::toString);
            List<Message> messages = engineCase.messages(TOPIC);
            assertEquals(List.of("1", "two", "2.5"), messages.stream().map(Message::position).toList());
            assertEquals(List.of("1", "\"two\"", "2.5"), messages.stream().map(message -> message.text("item")).toList());
            assertEquals(List.of("[1]", "[2.5]", "[two]"), engineCase.source().requests().stream()
                    .filter(request -> SEND.equals(request.line())).map(Received::bodyText).sorted().toList());
        }
    }
}
