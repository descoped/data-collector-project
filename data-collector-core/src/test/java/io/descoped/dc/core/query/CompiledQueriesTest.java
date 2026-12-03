package io.descoped.dc.core.query;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.descoped.dc.api.Specification;
import io.descoped.dc.api.context.ExecutionContext;
import io.descoped.dc.api.handler.QueryException;
import io.descoped.dc.api.handler.QueryFeature;
import io.descoped.dc.api.node.Query;
import io.descoped.dc.api.node.builder.QueryBuilder;
import io.descoped.dc.api.node.builder.SpecificationBuilder;
import io.descoped.dc.api.plan.Diagnostic;
import io.descoped.dc.api.plan.PlanException;
import io.descoped.dc.api.plan.Plans;
import io.descoped.dc.core.compile.CompiledPlan;
import io.descoped.dc.core.executor.Worker;
import io.descoped.dc.core.handler.Queries;
import io.descoped.dc.test.plan.PlanSteps;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static io.descoped.dc.api.Builders.context;
import static io.descoped.dc.api.Builders.execute;
import static io.descoped.dc.api.Builders.forEach;
import static io.descoped.dc.api.Builders.get;
import static io.descoped.dc.api.Builders.jqpath;
import static io.descoped.dc.api.Builders.nextPage;
import static io.descoped.dc.api.Builders.parallel;
import static io.descoped.dc.api.Builders.publish;
import static io.descoped.dc.api.Builders.regex;
import static io.descoped.dc.api.Builders.sequence;
import static io.descoped.dc.api.Builders.xpath;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * The queries of a specification: jq and regular expressions compiled once into the run's table, a query text that is
 * not a template, the values a binding gives a query, and the diagnostics of a query that does not compile, of a
 * <code>${</code> in a query text and of a binding no variable of the run reaches.
 */
class CompiledQueriesTest {

    static final String URL = "https://api.example.test/items";
    static final String JSON = "{\"items\": [{\"path\": \"/a\", \"id\": 1}, {\"path\": \"/b\", \"id\": 2}]}";
    static final String XML = "<a><b id=\"1\">one</b><b id=\"2\">two</b></a>";
    static final ObjectMapper MAPPER = new ObjectMapper();

    // a specification whose start function is the function start
    static SpecificationBuilder start() {
        return Specification.start("QUERIES", "queries", "start").configure(context().topic("queries"));
    }

    // the diagnostics a worker's build refuses a specification with
    static List<Diagnostic> refused(SpecificationBuilder specification) {
        Worker.WorkerBuilder builder = Worker.newBuilder().specification(specification.end());
        return assertThrows(PlanException.class, builder::build).diagnostics();
    }

    // a query evaluated in a context with the variables and the table of a compiled specification
    static QueryFeature query(QueryBuilder query, CompiledQueries queries, Map<String, Object> variables) {
        ExecutionContext context = new ExecutionContext.Builder().variables(new HashMap<>(variables)).build();
        context.services().register(CompiledQueries.class, queries);
        return Queries.from(context, PlanSteps.of(query.<Query>build()));
    }

    static QueryFeature query(QueryBuilder query, Map<String, Object> variables) {
        return query(query, CompiledQueries.of(Map.of(), Map.of()), variables);
    }

    @Test
    void thatTheTableHoldsEachQueryOnce() {
        CompiledPlan compiled = CompiledPlan.compile(Plans.compile(start()
                .function(get("start")
                        .url(URL)
                        .pipe(sequence(jqpath(".items[]")).expected(jqpath(".id")))
                        .pipe(parallel(jqpath(".items[]"))
                                .variable("position", jqpath(".id"))
                                .variable("short", regex(jqpath(".path"), "[a-z]+"))
                                .variable("again", regex(xpath("/a/b"), "[a-z]+"))
                                .pipe(publish("${position}"))))
                .end()).orElseThrow(), Map.of());

        assertEquals(List.of(), compiled.diagnostics());
        CompiledQueries queries = compiled.queries();
        assertEquals(Set.of(".items[]", ".id", ".path"), queries.jqTexts());
        assertEquals(Set.of("[a-z]+"), queries.regexTexts());
        assertSame(queries.jq(".id"), queries.jq(".id"));
        assertSame(queries.regex("[a-z]+"), queries.regex("[a-z]+"));
        // a query the table does not hold is compiled each time and not kept
        assertNotSame(queries.jq(".other"), queries.jq(".other"));
        assertEquals(Set.of(URL), compiled.texts().templateTexts(), "a query's text is not a template");
    }

    // a text, a number, a boolean, null and a JSON value, each as its own kind
    @Test
    void thatJqReadsABoundVariableTyped() throws Exception {
        Map<String, Object> variables = new HashMap<>();
        variables.put("text", "a");
        variables.put("number", 2L);
        variables.put("flag", true);
        variables.put("nothing", null);
        variables.put("json", MAPPER.readTree("{\"k\": [1, \"v\"]}"));
        QueryFeature query = query(jqpath("[$text, $number + 1, $flag, $nothing, $json, ($text | type), ($number | type)]")
                .bind("text").bind("number").bind("flag").bind("nothing").bind("json"), variables);

        assertEquals(MAPPER.readTree("[\"a\", 3, true, null, {\"k\": [1, \"v\"]}, \"string\", \"number\"]"),
                query.evaluateObject(JSON));
    }

    // a binding gives a name in the query a variable of another name; the moveit example's query reads the folder
    @Test
    void thatJqSelectsWithABinding() {
        QueryFeature query = query(jqpath(".items[] | select(.path == $rootFolder) | .id").bind("rootFolder", "folder"),
                Map.of("folder", "/b"));

        assertEquals("2", query.evaluateStringLiteral(JSON));
    }

    // a text compares as text; a number is a position, which a text in a predicate is not
    @Test
    void thatXPathReadsABoundVariableTyped() {
        assertEquals("two", query(xpath("/a/b[@id = $id]").bind("id"), Map.of("id", "2")).evaluateStringLiteral(XML));
        assertEquals("two", query(xpath("/a/b[$n]").bind("n"), Map.of("n", 2L)).evaluateStringLiteral(XML));
        assertEquals("one", query(xpath("/a/b[$n]").bind("n"), Map.of("n", "2")).evaluateStringLiteral(XML));
    }

    @Test
    void thatABoundVariableTheRunHasNotSetFailsNamingItAndTheBinding() {
        QueryFeature jq = query(jqpath(".items[] | select(.path == $root) | .id").bind("root", "rootFolder"), Map.of());
        QueryException jqFailure = assertThrows(QueryException.class, () -> jq.evaluateStringLiteral(JSON));
        assertEquals("The binding $root of the jq query is the variable rootFolder, which the run has not set",
                jqFailure.getMessage());

        QueryFeature xml = query(xpath("/a/b[@id = $id]").bind("id"), Map.of());
        QueryException xmlFailure = assertThrows(QueryException.class, () -> xml.evaluateStringLiteral(XML));
        assertEquals("The binding $id of the XPath query is the variable id, which the run has not set",
                xmlFailure.getMessage());
    }

    @Test
    void thatANullVariableFailsInXPath() {
        Map<String, Object> variables = new HashMap<>();
        variables.put("secret", null);
        QueryFeature xml = query(xpath("/a/b[@id = $id]").bind("id", "secret"), variables);

        QueryException failure = assertThrows(QueryException.class, () -> xml.evaluateStringLiteral(XML));
        assertEquals("The binding $id of the XPath query is the variable secret, which is null: XPath has no null",
                failure.getMessage());
    }

    // a value of the run is never part of a query: a ${ in the text is the text
    @Test
    void thatAQueryRunWithoutAWorkerDoesNotFillATemplate() {
        QueryFeature query = query(jqpath(".items[] | select(.path == \"${folder}\") | .id"), Map.of("folder", "/b"));

        assertNull(query.evaluateStringLiteral(JSON));
    }

    @Test
    void thatAJqQueryThatDoesNotCompileIsOneDiagnostic() {
        List<Diagnostic> diagnostics = refused(start().function(get("start")
                .url(URL)
                .pipe(sequence(jqpath(".items[] |")).expected(jqpath(".id ]")))));

        assertEquals(2, diagnostics.size(), diagnostics::toString);
        Diagnostic end = diagnostics.getFirst();
        assertEquals(Diagnostic.Severity.ERROR, end.severity());
        assertEquals("query.syntax", end.code());
        assertEquals("start#0:splitToListQuery", end.address().toString());
        assertEquals("expression", end.field());
        assertEquals(new Diagnostic.Range(10, 10), end.range(), "the end of the text");
        assertEquals("The jq query \".items[] |\" does not compile: Encountered \"<EOF>\" at line 1, column 10.",
                end.message());

        Diagnostic token = diagnostics.get(1);
        assertEquals("start#0:expectedQuery", token.address().toString());
        assertEquals(new Diagnostic.Range(4, 5), token.range(), "the ]");
        assertEquals("The jq query \".id ]\" does not compile: Encountered \" \"]\" \"] \"\" at line 1, column 5.",
                token.message());
    }

    @Test
    void thatAnXPathQueryThatDoesNotCompileIsOneDiagnostic() {
        List<Diagnostic> diagnostics = refused(start().function(get("start")
                .url(URL)
                .pipe(sequence(xpath("/feed/entry[")).expected(xpath("/entry/ns:id")))));

        assertEquals(1, diagnostics.size(), diagnostics::toString);
        Diagnostic diagnostic = diagnostics.getFirst();
        assertEquals("query.syntax", diagnostic.code());
        assertEquals("start#0:splitToListQuery", diagnostic.address().toString());
        assertEquals("expression", diagnostic.field());
        assertNull(diagnostic.range(), "the library does not say where");
        assertEquals("The XPath query \"/feed/entry[\" does not compile: A location path was expected, but the end of"
                + " the XPath expression was found instead.", diagnostic.message());
    }

    @Test
    void thatARegularExpressionThatDoesNotCompileIsOneDiagnostic() {
        List<Diagnostic> diagnostics = refused(start().function(get("start")
                .url(URL)
                .pipe(nextPage().output("next", regex(jqpath(".next"), "position=([0-9]+")))));

        assertEquals(1, diagnostics.size(), diagnostics::toString);
        Diagnostic diagnostic = diagnostics.getFirst();
        assertEquals("query.syntax", diagnostic.code());
        assertEquals("start#0:outputs[next]", diagnostic.address().toString());
        assertEquals("expression", diagnostic.field());
        assertEquals(new Diagnostic.Range(16, 16), diagnostic.range());
        assertEquals("The regular expression \"position=([0-9]+\" does not compile: Unclosed group near index 16",
                diagnostic.message());
    }

    @Test
    void thatAQueryTextWithATemplateIsOneDiagnostic() {
        List<Diagnostic> diagnostics = refused(start().function(get("start")
                .url(URL)
                .pipe(sequence(jqpath(".items[] | select(.path == \"${rootFolder}\")"))
                        .expected(xpath("/entry[@id = '${id}']/name")))));

        assertEquals(2, diagnostics.size(), diagnostics::toString);
        Diagnostic jq = diagnostics.getFirst();
        assertEquals("query.template", jq.code());
        assertEquals("start#0:splitToListQuery", jq.address().toString());
        assertEquals("expression", jq.field());
        assertEquals(new Diagnostic.Range(28, 41), jq.range(), "the ${rootFolder}");
        assertEquals("A query text is not a template: the ${ at offset 28 is not evaluated; a value of the run is given"
                + " to a query with a binding, which the query reads as $name", jq.message());

        Diagnostic xml = diagnostics.get(1);
        assertEquals("query.template", xml.code());
        assertEquals("start#0:expectedQuery", xml.address().toString());
        assertEquals(new Diagnostic.Range(14, 19), xml.range(), "the ${id}");
    }

    // the split query of a ForEach is evaluated without the run's variables, and so are the queries under it
    @Test
    void thatABindingOnTheSplitOfAForEachIsOneDiagnostic() {
        List<Diagnostic> diagnostics = refused(start().function(get("start")
                .url(URL)
                .pipe(forEach(jqpath(".items[] | select(.path == $root)").bind("root", "rootFolder"))
                        .pipe(execute("item").inputVariable("id", jqpath(".id == $id").bind("id"))))
                .pipe(execute("item")))
                .function(get("item").url(URL)));

        assertEquals(1, diagnostics.size(), diagnostics::toString);
        Diagnostic diagnostic = diagnostics.getFirst();
        assertEquals("query.binding-out-of-scope", diagnostic.code());
        assertEquals("start#0:splitToListQuery", diagnostic.address().toString());
        assertEquals("bindings", diagnostic.field());
        assertNull(diagnostic.range());
        assertEquals("The query is the split query of a ForEach, or under it, which is evaluated without the run's"
                + " variables: its bindings [$root] can have no value", diagnostic.message());
    }

    // a query reads a binding as $name: a name jq or XPath would read as something else refuses the specification
    @Test
    void thatABindingWithANameAQueryCannotReadIsOneDiagnostic() {
        List<Diagnostic> diagnostics = refused(start().function(get("start")
                .url(URL)
                .pipe(sequence(jqpath(".items[] | select(.path == $root)").bind("root").bind("a-b", "root").bind("", "root"))
                        .expected(jqpath(".id")))));

        assertEquals(1, diagnostics.size(), diagnostics::toString);
        Diagnostic diagnostic = diagnostics.getFirst();
        assertEquals("query.binding-name", diagnostic.code());
        assertEquals("start#0:splitToListQuery", diagnostic.address().toString());
        assertEquals("bindings", diagnostic.field());
        assertNull(diagnostic.range());
        assertEquals("A query reads a binding as $name, so its name is a letter or an underscore, then letters, digits"
                + " and underscores: [a-b, ]", diagnostic.message());
    }

    // the function is reached from two places, so its query is at two addresses: reported once, at the first
    @Test
    void thatAWrongQueryInAFunctionCalledFromTwoPlacesIsOneDiagnostic() {
        List<Diagnostic> diagnostics = refused(start()
                .function(get("start").url(URL).pipe(execute("items")).pipe(execute("items")))
                .function(get("items").url(URL).pipe(sequence(jqpath(".items[")).expected(jqpath(".id")))));

        assertEquals(1, diagnostics.size(), diagnostics::toString);
        assertEquals("start#0/items#0:splitToListQuery", diagnostics.getFirst().address().toString());
    }
}
