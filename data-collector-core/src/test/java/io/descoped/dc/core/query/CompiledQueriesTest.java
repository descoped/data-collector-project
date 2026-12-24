package io.descoped.dc.core.query;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.descoped.dc.api.model.Specification;
import io.descoped.dc.api.plan.Diagnostic;
import io.descoped.dc.api.query.QueryException;
import io.descoped.dc.core.TextModels;
import io.descoped.dc.core.compile.CompiledModel;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * The queries of a specification: each compiled once by its language into the run's table, a query text that is not
 * a template, the values a binding gives a query, and the diagnostics of a query that does not compile, of a
 * <code>${</code> in a query text and of a binding no variable of the run reaches. A query is evaluated as the engine
 * that runs the model evaluates it: by its language, with the values of its bindings ({@link QueryBindings#of}).
 */
class CompiledQueriesTest {

    static final String URL = "https://api.example.test/items";
    static final String JSON = "{\"items\": [{\"path\": \"/a\", \"id\": 1}, {\"path\": \"/b\", \"id\": 2}]}";
    static final String XML = "<a><b id=\"1\">one</b><b id=\"2\">two</b></a>";
    static final ObjectMapper MAPPER = new ObjectMapper();
    static final JqLanguage JQ = new JqLanguage();
    static final XPathLanguage XPATH = new XPathLanguage();
    static final String SYNTAX = "query.syntax";
    static final String TEXT = "text";
    static final String BINDINGS = "bindings";
    static final String SPLIT = "start#0:split";
    static final String ID = ".id";
    static final String LETTERS = "[a-z]+";
    static final String BY_ID = "/a/b[@id = $id]";
    static final String BY_POSITION = "/a/b[$n]";
    // the binding of BY_ID and the variable of the same name; and of BY_POSITION
    static final String ID_VARIABLE = "id";
    static final String N_VARIABLE = "n";
    static final String TWO = "2";

    // a specification of one function, start, with the steps given
    static String start(String steps) {
        return """
                specification QUERIES "queries" {
                  uses api 1, jq 1, xpath 1, regex 1
                  topic "queries"

                  get start "https://api.example.test/items" {
                %s
                  }
                }
                """.formatted(steps);
    }

    // the diagnostics of the compile of a model, which a worker's build refuses it with
    static List<Diagnostic> refused(Specification model) {
        return CompiledModel.compile(model).diagnostics();
    }

    // the results of a jq query on the JSON document, in the scope of its bindings
    static List<JsonNode> jq(String query, Map<String, String> bindings, Map<String, Object> variables) throws Exception {
        List<JsonNode> results = new ArrayList<>();
        for (Object result : JQ.compile(query).split(MAPPER.readTree(JSON), QueryBindings.of(JQ, bindings, variables))) {
            results.add((JsonNode) result);
        }
        return results;
    }

    // the text of the first result of a jq query: a number or a text gives its text, anything else null
    static String jqText(String query, Map<String, String> bindings, Map<String, Object> variables) throws Exception {
        List<JsonNode> results = jq(query, bindings, variables);
        return results.isEmpty() || !(results.getFirst().isNumber() || results.getFirst().isTextual())
                ? null : results.getFirst().asText();
    }

    // the text of the first node an XPath query finds in the XML document, with the variables of its bindings
    static String xpathText(String query, Map<String, String> bindings, Map<String, Object> variables) {
        Object document = XPATH.parse(XML.getBytes(StandardCharsets.UTF_8));
        return (String) XPATH.compile(query).value(document, QueryBindings.of(XPATH, bindings, variables));
    }

    @Test
    void thatTheTableHoldsEachQueryOnce() {
        CompiledModel compiled = CompiledModel.compile(TextModels.read(start("""
                    items jq '.items[]' key jq '.id' {
                      var short = jq '.path' | regex '[a-z]+'
                      var again = xpath '/a/b' | regex '[a-z]+'
                      var id    = jq '.id'
                      store entry
                    }
                """)));

        assertEquals(List.of(), compiled.diagnostics());
        CompiledQueries queries = compiled.queries();
        assertEquals(Set.of(".items[]", ID, ".path"), queries.texts("jq"));
        assertEquals(Set.of(LETTERS), queries.texts("regex"));
        assertEquals(Set.of("/a/b"), queries.texts("xpath"));
        assertSame(queries.query("jq", ID), queries.query("jq", ID));
        assertSame(queries.query("regex", LETTERS), queries.query("regex", LETTERS));
        assertEquals(0, queries.misses());
        // a query the table does not hold is compiled each time and not kept
        assertNotSame(queries.query("jq", ".other"), queries.query("jq", ".other"));
        assertEquals(2, queries.misses());
    }

    // a text, a number, a boolean, null and a JSON value, each as its own kind
    @Test
    void thatJqReadsABoundVariableTyped() throws Exception {
        Map<String, Object> variables = new HashMap<>();
        variables.put(TEXT, "a");
        variables.put("number", 2L);
        variables.put("flag", true);
        variables.put("nothing", null);
        variables.put("json", MAPPER.readTree("{\"k\": [1, \"v\"]}"));
        Map<String, String> bindings = new LinkedHashMap<>();
        for (String name : List.of(TEXT, "number", "flag", "nothing", "json")) {
            bindings.put(name, name);
        }

        assertEquals(MAPPER.readTree("[\"a\", 3, true, null, {\"k\": [1, \"v\"]}, \"string\", \"number\"]"),
                jq("[$text, $number + 1, $flag, $nothing, $json, ($text | type), ($number | type)]", bindings, variables)
                        .getFirst());
    }

    // a binding gives a name in the query a variable of another name; the moveit example's query reads the folder
    @Test
    void thatJqSelectsWithABinding() throws Exception {
        String folder = "folder";
        assertEquals(TWO, jqText(".items[] | select(.path == $rootFolder) | .id", Map.of("rootFolder", folder),
                Map.of(folder, "/b")));
    }

    // a text compares as text; a number is a position, which a text in a predicate is not
    @Test
    void thatXPathReadsABoundVariableTyped() {
        Map<String, String> id = Map.of(ID_VARIABLE, ID_VARIABLE);
        Map<String, String> n = Map.of(N_VARIABLE, N_VARIABLE);
        assertEquals("two", xpathText(BY_ID, id, Map.of(ID_VARIABLE, TWO)));
        assertEquals("two", xpathText(BY_POSITION, n, Map.of(N_VARIABLE, 2L)));
        assertEquals("one", xpathText(BY_POSITION, n, Map.of(N_VARIABLE, TWO)));
    }

    @Test
    void thatABoundVariableTheRunHasNotSetFailsNamingItAndTheBinding() {
        Map<String, String> rootBinding = Map.of("root", "rootFolder");
        QueryException jqFailure = assertThrows(QueryException.class,
                () -> jqText(".items[] | select(.path == $root) | .id", rootBinding, Map.of()));
        assertEquals("The binding $root of the jq query is the variable rootFolder, which the run has not set",
                jqFailure.getMessage());

        Map<String, String> idBinding = Map.of(ID_VARIABLE, ID_VARIABLE);
        QueryException xmlFailure = assertThrows(QueryException.class,
                () -> xpathText(BY_ID, idBinding, Map.of()));
        assertEquals("The binding $id of the XPath query is the variable id, which the run has not set",
                xmlFailure.getMessage());
    }

    @Test
    void thatANullVariableFailsInXPath() {
        Map<String, Object> variables = new HashMap<>();
        variables.put("secret", null);

        Map<String, String> secretBinding = Map.of(ID_VARIABLE, "secret");
        QueryException failure = assertThrows(QueryException.class,
                () -> xpathText(BY_ID, secretBinding, variables));
        assertEquals("The binding $id of the XPath query is the variable secret, which is null: XPath has no null",
                failure.getMessage());
    }

    // a value of the run is never part of a query: a ${ in the text is the text
    @Test
    void thatAQueryDoesNotFillATemplate() throws Exception {
        assertNull(jqText(".items[] | select(.path == \"${folder}\") | .id", Map.of(), Map.of("folder", "/b")));
    }

    @Test
    void thatAJqQueryThatDoesNotCompileIsOneDiagnostic() {
        List<Diagnostic> diagnostics = refused(TextModels.read(start("""
                    items jq '.items[] |' key jq '.id ]' {
                      store entry
                    }
                """)));

        assertEquals(2, diagnostics.size(), diagnostics::toString);
        Diagnostic end = diagnostics.getFirst();
        assertEquals(Diagnostic.Severity.ERROR, end.severity());
        assertEquals(SYNTAX, end.code());
        assertEquals(SPLIT, end.address().toString());
        assertEquals(TEXT, end.field());
        assertEquals(new Diagnostic.Range(10, 10), end.range(), "the end of the text");
        assertEquals("The jq query \".items[] |\" does not compile: Encountered \"<EOF>\" at line 1, column 10.",
                end.message());

        Diagnostic token = diagnostics.get(1);
        assertEquals("start#0:key", token.address().toString());
        assertEquals(new Diagnostic.Range(4, 5), token.range(), "the ]");
        assertEquals("The jq query \".id ]\" does not compile: Encountered \" \"]\" \"] \"\" at line 1, column 5.",
                token.message());
    }

    @Test
    void thatAnXPathQueryThatDoesNotCompileIsOneDiagnostic() {
        List<Diagnostic> diagnostics = refused(TextModels.read(start("""
                    items xpath '/feed/entry[' key xpath '/entry/ns:id' {
                      store entry
                    }
                """)));

        assertEquals(1, diagnostics.size(), diagnostics::toString);
        Diagnostic diagnostic = diagnostics.getFirst();
        assertEquals(SYNTAX, diagnostic.code());
        assertEquals(SPLIT, diagnostic.address().toString());
        assertEquals(TEXT, diagnostic.field());
        assertNull(diagnostic.range(), "the library does not say where");
        assertEquals("The XPath query \"/feed/entry[\" does not compile: A location path was expected, but the end of"
                + " the XPath expression was found instead.", diagnostic.message());
    }

    @Test
    void thatARegularExpressionThatDoesNotCompileIsOneDiagnostic() {
        List<Diagnostic> diagnostics = refused(TextModels.read(start("""
                    items jq '.items[]' key jq '.next' | regex 'position=([0-9]+' {
                      store entry
                    }
                """)));

        assertEquals(1, diagnostics.size(), diagnostics::toString);
        Diagnostic diagnostic = diagnostics.getFirst();
        assertEquals(SYNTAX, diagnostic.code());
        assertEquals("start#0:key", diagnostic.address().toString());
        assertEquals(TEXT, diagnostic.field());
        assertEquals(new Diagnostic.Range(16, 16), diagnostic.range());
        assertEquals("The regular expression \"position=([0-9]+\" does not compile: Unclosed group near index 16",
                diagnostic.message());
    }

    @Test
    void thatAQueryTextWithATemplateIsOneDiagnostic() {
        List<Diagnostic> diagnostics = refused(TextModels.read(start("""
                    items jq '.items[] | select(.path == "${rootFolder}")' key xpath '/entry[@id = ''${id}'']/name' {
                      store entry
                    }
                """)));

        assertEquals(2, diagnostics.size(), diagnostics::toString);
        Diagnostic jq = diagnostics.getFirst();
        assertEquals("query.template", jq.code());
        assertEquals(SPLIT, jq.address().toString());
        assertEquals(TEXT, jq.field());
        assertEquals(new Diagnostic.Range(28, 41), jq.range(), "the ${rootFolder}");
        assertEquals("A query string is not a template: the ${ at offset 28 is not evaluated; a value of the run is"
                + " passed to a query with a binding, which the query reads as $name", jq.message());

        Diagnostic xml = diagnostics.get(1);
        assertEquals("query.template", xml.code());
        assertEquals("start#0:key", xml.address().toString());
        assertEquals(new Diagnostic.Range(14, 19), xml.range(), "the ${id}");
    }

    // the split of an each is evaluated without the step's names, and so are the queries under it
    @Test
    void thatABindingOnTheSplitOfAnEachIsOneDiagnostic() {
        List<Diagnostic> diagnostics = refused(TextModels.read("""
                specification QUERIES "queries" {
                  uses api 1, jq 1
                  topic "queries"

                  get start "https://api.example.test/items" {
                    each jq '.items[] | select(.path == $root)' with { root = rootFolder } {
                      call item(id = jq '.id == $id' with { id })
                    }
                    call item(id = jq '.id')
                  }

                  get item(id) "https://api.example.test/items" {
                  }
                }
                """));

        assertEquals(1, diagnostics.size(), diagnostics::toString);
        Diagnostic diagnostic = diagnostics.getFirst();
        assertEquals("query.binding-out-of-scope", diagnostic.code());
        assertEquals(SPLIT, diagnostic.address().toString());
        assertEquals(BINDINGS, diagnostic.field());
        assertNull(diagnostic.range());
        assertEquals("The query is the split query of a ForEach, or under it, which is evaluated without the run's"
                + " variables: its bindings [$root] can have no value", diagnostic.message());
    }

    // a query reads a binding as $name: a name jq or XPath would read as something else refuses the specification; a
    // binding with an empty name neither the text nor the model can hold
    @Test
    void thatABindingWithANameAQueryCannotReadIsOneDiagnostic() {
        List<Diagnostic> diagnostics = refused(TextModels.read(start("""
                    items jq '.items[] | select(.path == $root)' with { root, a-b = root } key jq '.id' {
                      store entry
                    }
                """)));

        assertEquals(1, diagnostics.size(), diagnostics::toString);
        Diagnostic diagnostic = diagnostics.getFirst();
        assertEquals("query.binding-name", diagnostic.code());
        assertEquals(SPLIT, diagnostic.address().toString());
        assertEquals(BINDINGS, diagnostic.field());
        assertNull(diagnostic.range());
        assertEquals("A query reads a binding as $name, so its name is a letter or an underscore, then letters, digits"
                + " and underscores: [a-b]", diagnostic.message());
    }

    // the function is called from two places, and compiled once: reported once
    @Test
    void thatAWrongQueryInAFunctionCalledFromTwoPlacesIsOneDiagnostic() {
        List<Diagnostic> diagnostics = refused(TextModels.read("""
                specification QUERIES "queries" {
                  uses api 1, jq 1
                  topic "queries"

                  get start "https://api.example.test/items" {
                    call items()
                    call items()
                  }

                  get items "https://api.example.test/items" {
                    items jq '.items[' key jq '.id' {
                      store entry
                    }
                  }
                }
                """));

        assertEquals(1, diagnostics.size(), diagnostics::toString);
        assertEquals("items#0:split", diagnostics.getFirst().address().toString());
    }
}
