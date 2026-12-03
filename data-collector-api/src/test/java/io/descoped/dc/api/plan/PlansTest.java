package io.descoped.dc.api.plan;

import io.descoped.dc.api.ExampleSpecificationsTest;
import io.descoped.dc.api.ModelDumpTest;
import io.descoped.dc.api.Specification;
import io.descoped.dc.api.node.Execute;
import io.descoped.dc.api.node.FlowContext;
import io.descoped.dc.api.node.Get;
import io.descoped.dc.api.node.Node;
import io.descoped.dc.api.node.NodeWithId;
import io.descoped.dc.api.node.Paginate;
import io.descoped.dc.api.node.Security;
import io.descoped.dc.api.node.Template;
import io.descoped.dc.api.node.WhenVariableIsNull;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestFactory;

import java.io.IOException;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import static io.descoped.dc.api.Builders.bodyContains;
import static io.descoped.dc.api.Builders.bodyPublisher;
import static io.descoped.dc.api.Builders.context;
import static io.descoped.dc.api.Builders.execute;
import static io.descoped.dc.api.Builders.get;
import static io.descoped.dc.api.Builders.jqpath;
import static io.descoped.dc.api.Builders.paginate;
import static io.descoped.dc.api.Builders.parallel;
import static io.descoped.dc.api.Builders.post;
import static io.descoped.dc.api.Builders.publish;
import static io.descoped.dc.api.Builders.regex;
import static io.descoped.dc.api.Builders.status;
import static io.descoped.dc.api.Builders.whenVariableIsNull;
import static io.descoped.dc.api.Builders.xpath;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PlansTest {

    private static final String SECRET_URL = "http://secret.example/api?api_key=k3y-in-url";
    private static final String SECRET_HEADER = "Bearer s3cr3t-header";
    private static final String SECRET_BODY = "s3cr3t-body";

    // a paginate whose page calls the same function from two places: a step of its own, and a step of a parallel
    static Specification twoCallers() {
        return Specification.start("two-callers", "a function called from two places", "loop")
                .configure(context().topic("topic"))
                .function(paginate("loop")
                        .variable("fromPosition", "${nextPosition}")
                        .iterate(execute("page").inputVariable("first", jqpath(".first")))
                        .until(whenVariableIsNull("nextPosition")))
                .function(get("page")
                        .url("http://localhost/page")
                        .validate(status().success(200, bodyContains(jqpath(".status"), "ok")))
                        .pipe(execute("doc"))
                        .pipe(parallel(xpath("/feed/entry"))
                                .variable("position", xpath("/entry/id"))
                                .pipe(execute("doc"))
                                .pipe(publish("${position}"))
                                .pipe(publish("${position}"))))
                .function(get("doc")
                        .url("http://localhost/doc")
                        .pipe(parallel(regex(xpath("/a"), "[0-9]+"))))
                .end();
    }

    // every address of the plan, in the order of a depth first walk
    static List<String> addresses(PlanStep step) {
        List<String> addresses = new ArrayList<>();
        addresses.add(step.address().toString());
        for (PlanStep child : step.children()) {
            addresses.addAll(addresses(child));
        }
        return addresses;
    }

    @Test
    void thatAFunctionCalledFromTwoPlacesGetsTwoSubtreesWithTwoAddresses() {
        Compilation compilation = Plans.compile(twoCallers());
        assertEquals(List.of(), compilation.diagnostics());
        PlanStep page = compilation.orElseThrow().root().children("targets").getFirst().target();

        PlanStep fromTheStep = page.children("steps").get(0).target();
        PlanStep fromTheParallel = page.children("steps").get(1).children("steps").get(0).target();

        assertEquals("loop#0/page#0/doc", fromTheStep.address().toString());
        assertEquals("loop#0/page#1.0/doc", fromTheParallel.address().toString());
        assertEquals(fromTheStep.node(), fromTheParallel.node());
        assertNotEquals(fromTheStep.address(), fromTheParallel.address());
        assertEquals("loop#0/page#0/doc#0:splitQuery", fromTheStep.children("steps").getFirst().child("splitQuery").address().toString());
        assertEquals("loop#0/page#1.0/doc#0:splitQuery", fromTheParallel.children("steps").getFirst().child("splitQuery").address().toString());
        assertEquals("doc", fromTheStep.functionId());
        assertEquals("doc", fromTheParallel.children("steps").getFirst().functionId());
    }

    @Test
    void thatStepsUnderStepsAndPartsHaveTheirAddresses() {
        PlanStep loop = Plans.compile(twoCallers()).orElseThrow().root();
        List<String> addresses = addresses(loop);

        assertEquals(List.of(
                "loop",
                "loop#0",
                "loop#0/page",
                "loop#0/page:responseValidators[0]",
                "loop#0/page:responseValidators[0]:success[200][0]",
                "loop#0/page:responseValidators[0]:success[200][0]:query",
                "loop#0/page#0",
                "loop#0/page#0/doc",
                "loop#0/page#0/doc:responseValidators[0]",
                "loop#0/page#0/doc#0",
                "loop#0/page#0/doc#0:splitQuery",
                "loop#0/page#0/doc#0:splitQuery:query",
                "loop#0/page#1",
                "loop#0/page#1:splitQuery",
                "loop#0/page#1:variables[position]",
                "loop#0/page#1.0",
                "loop#0/page#1.0/doc",
                "loop#0/page#1.0/doc:responseValidators[0]",
                "loop#0/page#1.0/doc#0",
                "loop#0/page#1.0/doc#0:splitQuery",
                "loop#0/page#1.0/doc#0:splitQuery:query",
                "loop#0/page#1.1",
                "loop#0/page#1.2",
                "loop#0:inputVariables[first]",
                "loop:condition"), addresses);
    }

    @Test
    void thatAChildIsFoundByWhereItIs() {
        PlanStep loop = Plans.compile(twoCallers()).orElseThrow().root();
        PlanStep execute = loop.children("targets").getFirst();
        PlanStep page = execute.target();
        PlanStep parallel = page.children("steps").get(1);

        assertEquals("loop:condition", loop.child("condition").address().toString());
        assertEquals("WhenVariableIsNull", loop.child("condition").kind());
        assertEquals("loop#0:inputVariables[first]", execute.child("inputVariables", "first").address().toString());
        assertNull(execute.child("inputVariables", "second"));
        assertNull(loop.child("nothing"));
        assertEquals(List.of(), loop.children("nothing"));
        assertNull(page.target());
        assertEquals("loop#0/page:responseValidators[0]:success[200][0]",
                page.children("responseValidators").getFirst().children("success", "200").getFirst().address().toString());

        // two equal nodes at two places are two steps
        PlanStep first = parallel.children("steps").get(1);
        PlanStep second = parallel.children("steps").get(2);
        assertEquals(first.node(), second.node());
        assertEquals("loop#0/page#1.1", first.address().toString());
        assertEquals("loop#0/page#1.2", second.address().toString());
        List<PlanStep> children = parallel.children();
        assertThrows(UnsupportedOperationException.class, children::clear);
    }

    // every function executes the next one from two places, so the plan doubles at every link: 2^30 steps unbounded
    @Test
    void thatAPlanThatGrowsPastTheLimitIsOneDiagnosticAndNoPlan() {
        List<Node> chain = new ArrayList<>();
        for (int i = 0; i < 30; i++) {
            Execute next = new Execute("f" + (i + 1), List.of(), Map.of());
            chain.add(new Paginate("f" + i, Map.of(), List.of(next, next), 0, new WhenVariableIsNull("next"), false, null));
        }
        chain.add(new Paginate("f30", Map.of(), List.of(), 0, new WhenVariableIsNull("next"), false, null));

        Compilation compilation = Plans.compile(specification("f0", functions(chain.toArray(Node[]::new))));

        assertNull(compilation.plan());
        assertEquals(1, compilation.diagnostics().size(), compilation.diagnostics().toString());
        Diagnostic diagnostic = compilation.diagnostics().getFirst();
        assertEquals("plan.too-large", diagnostic.code());
        assertNull(diagnostic.address());
        assertTrue(diagnostic.message().contains("100000"), diagnostic.message());
    }

    @Test
    void thatAnUnknownExecuteIdGivesOneDiagnosticAndNoPlan() {
        Paginate loop = new Paginate("loop", Map.of(), List.of(new Execute("missing", List.of(), Map.of())), 0,
                new WhenVariableIsNull("next"), false, null);
        Compilation compilation = Plans.compile(specification("loop", functions(loop)));

        assertTrue(compilation.hasErrors());
        assertNull(compilation.plan());
        assertEquals(1, compilation.diagnostics().size(), compilation.diagnostics().toString());
        Diagnostic diagnostic = compilation.diagnostics().getFirst();
        assertEquals(Diagnostic.Severity.ERROR, diagnostic.severity());
        assertEquals("execute.unknown-function", diagnostic.code());
        assertEquals("loop#0", diagnostic.address().toString());
        assertEquals("executeId", diagnostic.field());
        assertTrue(diagnostic.message().contains("'missing'"), diagnostic.message());
    }

    @Test
    void thatAnUnknownExecuteIdInAFunctionReachedTwiceIsReportedOnce() {
        Get caller = getWith("caller", new Execute("callee", List.of(), Map.of()), new Execute("callee", List.of(), Map.of()));
        Get callee = getWith("callee", new Execute("missing", List.of(), Map.of()));
        Compilation compilation = Plans.compile(specification("caller", functions(caller, callee)));

        assertEquals(1, compilation.diagnostics().size(), compilation.diagnostics().toString());
        assertEquals("caller#0/callee#0", compilation.diagnostics().getFirst().address().toString());
    }

    @Test
    void thatACycleGivesOneDiagnosticWithItsPathAndNoPlan() {
        Get start = getWith("start", new Execute("a", List.of(), Map.of()), new Execute("b", List.of(), Map.of()));
        Get a = getWith("a", new Execute("b", List.of(), Map.of()));
        Get b = getWith("b", new Execute("a", List.of(), Map.of()));
        Compilation compilation = Plans.compile(specification("start", functions(start, a, b)));

        assertNull(compilation.plan());
        assertEquals(1, compilation.diagnostics().size(), compilation.diagnostics().toString());
        Diagnostic diagnostic = compilation.diagnostics().getFirst();
        assertEquals("execute.cycle", diagnostic.code());
        assertEquals("start#0/a#0/b#0", diagnostic.address().toString());
        assertTrue(diagnostic.message().endsWith("a -> b -> a"), diagnostic.message());
    }

    @Test
    void thatAFunctionThatExecutesItselfIsACycle() {
        Get self = getWith("self", new Execute("self", List.of(), Map.of()));
        Compilation compilation = Plans.compile(specification("self", functions(self)));

        assertEquals(List.of("execute.cycle"), compilation.diagnostics().stream().map(Diagnostic::code).toList());
        assertEquals("self#0", compilation.diagnostics().getFirst().address().toString());
        assertTrue(compilation.diagnostics().getFirst().message().endsWith("self -> self"));
    }

    @Test
    void thatAMissingStartFunctionGivesOneDiagnosticAndNoPlan() {
        Compilation compilation = Plans.compile(specification("absent", functions(getWith("present"))));

        assertNull(compilation.plan());
        assertEquals(1, compilation.diagnostics().size());
        Diagnostic diagnostic = compilation.diagnostics().getFirst();
        assertEquals("specification.no-start-function", diagnostic.code());
        assertNull(diagnostic.address());
        assertEquals("startFunctionId", diagnostic.field());
        PlanException refused = assertThrows(PlanException.class, compilation::orElseThrow);
        assertEquals(compilation.diagnostics(), refused.diagnostics());
        assertTrue(refused.getMessage().contains("specification.no-start-function (specification) (startFunctionId): "),
                refused.getMessage());
    }

    @Test
    void thatAFunctionTheStartFunctionDoesNotReachIsNotExpanded() {
        Get start = getWith("start");
        Get unreached = getWith("unreached", new Execute("missing", List.of(), Map.of()));
        Compilation compilation = Plans.compile(specification("start", functions(start, unreached)));

        assertEquals(List.of(), compilation.diagnostics());
        assertEquals(List.of("start"), addresses(compilation.orElseThrow().root()));
    }

    @TestFactory
    Stream<DynamicTest> everyExampleCompilesWithNoDiagnostic() throws IOException {
        return ExampleSpecificationsTest.documents().stream()
                .map(document -> DynamicTest.dynamicTest(ExampleSpecificationsTest.name(document), () -> {
                    Specification specification = Specification.deserialize(Files.readString(document)).end();
                    Compilation compilation = Plans.compile(specification);
                    assertEquals(List.of(), compilation.diagnostics());
                    assertSame(specification, compilation.orElseThrow().specification());
                    assertEquals(specification.startFunctionId(), compilation.orElseThrow().root().address().toString());
                }));
    }

    @Test
    void theHandBuiltSpecificationCompilesWithNoDiagnostic() {
        Compilation compilation = Plans.compile(ModelDumpTest.handBuilt().end());

        assertEquals(List.of(), compilation.diagnostics());
        assertNotNull(compilation.plan());
    }

    // a diagnostic, an address and a step name where they are, never what a node holds
    @Test
    void thatDiagnosticsAndAddressesPrintNoUrlHeaderValueOrBody() {
        Specification refused = Specification.start("secrets", "secrets", "loop")
                .configure(context().topic("topic").header("Authorization", SECRET_HEADER))
                .function(paginate("loop")
                        .iterate(execute("send"))
                        .until(whenVariableIsNull("next")))
                .function(post("send")
                        .url(SECRET_URL)
                        .header("Authorization", SECRET_HEADER)
                        .data(bodyPublisher().plainText(SECRET_BODY)))
                .end();
        Compilation compiled = Plans.compile(refused);
        Compilation withAnError = Plans.compile(new Specification(refused.id(), refused.name(), refused.flowContext(),
                refused.security(), "loop", withExecuteOf(refused.functions(), "send-" + "missing")));

        List<String> texts = new ArrayList<>();
        texts.addAll(addresses(compiled.orElseThrow().root()));
        texts.add(compiled.orElseThrow().toString());
        stepTexts(compiled.orElseThrow().root(), texts);
        for (Diagnostic diagnostic : withAnError.diagnostics()) {
            texts.add(diagnostic.toString());
            texts.add(diagnostic.message());
        }
        texts.add(new PlanException(withAnError.diagnostics()).getMessage());

        assertFalse(withAnError.diagnostics().isEmpty());
        for (String text : texts) {
            assertFalse(text.contains("k3y-in-url") || text.contains("secret.example") || text.contains("s3cr3t"), text);
        }
    }

    private static void stepTexts(PlanStep step, List<String> texts) {
        texts.add(step.toString());
        step.children().forEach(child -> stepTexts(child, texts));
    }

    // the functions with one more target on the start function's paginate, an execute of an id that is no function
    private static Map<String, Node> withExecuteOf(Map<String, Node> functions, String id) {
        Map<String, Node> changed = new LinkedHashMap<>(functions);
        Paginate loop = (Paginate) functions.get("loop");
        List<Execute> targets = new ArrayList<>(loop.targets());
        targets.add(new Execute(id, List.of(), Map.of()));
        changed.put("loop", new Paginate(loop.id(), loop.variables(), targets, loop.threshold(), loop.condition(),
                loop.addPageContent(), loop.positionVariable()));
        return changed;
    }

    private static Get getWith(String id, Node... steps) {
        return new Get(id, new Template("http://localhost/" + id), Map.of(), List.of(), List.of(), List.of(steps), List.of());
    }

    private static Map<String, Node> functions(Node... functions) {
        Map<String, Node> byId = new LinkedHashMap<>();
        for (Node function : functions) {
            byId.put(((NodeWithId) function).id(), function);
        }
        return byId;
    }

    // a specification made as a record, so SpecificationBuilder.end() does not refuse what the compile is to find
    private static Specification specification(String startFunctionId, Map<String, Node> functions) {
        return new Specification("plan-test", "plan test", new FlowContext(Map.of(), Map.of(), Map.of("global.topic", "topic")),
                new Security(null, List.of()), startFunctionId, functions);
    }
}
