package io.descoped.dc.core.el;

import io.descoped.dc.api.Specification;
import io.descoped.dc.api.node.Expression;
import io.descoped.dc.api.node.JqPath;
import io.descoped.dc.api.node.NodeWalker;
import io.descoped.dc.api.node.RegEx;
import io.descoped.dc.api.node.Template;
import io.descoped.dc.api.node.XPath;
import io.descoped.dc.api.plan.Plan;
import io.descoped.dc.api.plan.PlanStep;
import io.descoped.dc.api.plan.Plans;
import io.descoped.dc.core.compile.CompiledPlan;
import org.apache.commons.jexl3.JexlException;
import org.apache.commons.jexl3.JexlInfo;
import org.apache.commons.jexl3.JexlScript;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.lang.reflect.RecordComponent;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Every expression the example specifications use, read through the model, parses with the sandbox's engine and
 * features, and core's compile of each example finds nothing wrong; JEXL gives the variables each one reads, and the
 * line and the column of the error of one that does not parse. The count of distinct expressions makes a new example, or a changed one, show up here.
 * <p>
 * The texts are those of the nodes the start function reaches ({@link NodeWalker}) and of their parts, and the
 * specification's variables and identities: each template, each expression and each text in a map; a jq or an XPath
 * query's text is not a template and holds none. A template and a map's text give each expression the template scanner
 * finds in them; an expression gives its first one, or its whole text when it holds none, as it is evaluated.
 */
class ExampleExpressionsTest {

    static final Path REPOSITORY = repository();

    private static Path repository() {
        for (Path dir = Path.of("").toAbsolutePath(); dir != null; dir = dir.getParent()) {
            if (Files.isDirectory(dir.resolve("examples").resolve("specs"))) {
                return dir;
            }
        }
        throw new IllegalStateException("examples/specs not found above " + Path.of("").toAbsolutePath());
    }

    // every examples/specs/*.json, sorted, then the server's page-test.json
    static List<Path> documents() throws IOException {
        List<Path> specifications;
        try (Stream<Path> files = Files.list(REPOSITORY.resolve("examples").resolve("specs"))) {
            specifications = files.filter(path -> path.toString().endsWith(".json")).sorted().toList();
        }
        Path pageTest = REPOSITORY.resolve("data-collector-server/src/main/resources/worker.config/page-test.json");
        return Stream.concat(specifications.stream(), Stream.of(pageTest)).toList();
    }

    // the JEXL texts of every example, each with the parsed expression the compiler made of it
    static Map<String, ParsedExpression> exampleExpressions() throws IOException {
        Map<String, ParsedExpression> found = new TreeMap<>();
        for (Path document : documents()) {
            Specification specification = Specification.deserialize(Files.readString(document)).end();
            Texts texts = new Texts();
            NodeWalker.walk(specification, texts::read);
            texts.read(specification.flowContext().variables());
            texts.read(specification.security());
            texts.templates.forEach(text -> ExpressionCompiler.template(text).expressions()
                    .forEach(parsed -> found.putIfAbsent(parsed.expression(), parsed)));
            texts.expressions.forEach(text -> {
                ParsedExpression parsed = ExpressionCompiler.expression(text).parsed();
                found.putIfAbsent(parsed.expression(), parsed);
            });
        }
        return found;
    }

    // a new example, or a changed one, that adds or drops an expression changes the count
    static final int DISTINCT_EXPRESSIONS = 62;

    @Test
    void thatEveryExampleExpressionParses() throws IOException {
        Map<String, ParsedExpression> expressions = exampleExpressions();
        // a text whose expression does not parse would not have compiled
        expressions.forEach((text, parsed) -> assertNotNull(parsed.parsed(), text));
        assertEquals(DISTINCT_EXPRESSIONS, expressions.size(), () -> String.join("\n", expressions.keySet()));
    }

    // a method call ends a path (cast.toLong(...) reads cast), and a quoted key is a segment (ENV.'a.b' reads ENV and a.b)
    @Test
    void thatJexlGivesTheVariablesAnExpressionReads() throws IOException {
        Map<String, ParsedExpression> expressions = exampleExpressions();
        expressions.forEach((text, parsed) -> assertFalse(variables(parsed).isEmpty(), text));
        assertEquals(Set.of("position"), variables(expressions.get("position")));
        assertEquals(Set.of("cast", "contentStream"),
                variables(expressions.get("cast.toLong(contentStream.lastOrInitialPosition(0)) + 1")));
        assertEquals(Set.of("cast", "fromStartPosition", "updateId"),
                variables(expressions.get("fromStartPosition == 1L ? (cast.toLong(updateId)) : fromStartPosition")));
        assertEquals(Set.of("nextPage", "totalPages"), variables(expressions.get("nextPage > totalPages")));
        assertEquals(Set.of("ENV.ssb.altinn.appId"), variables(expressions.get("ENV.'ssb.altinn.appId'")));
    }

    // the text is an example's with its last operand missing; JEXL gives the line and the column in the expression, of
    // the operator that lacks its operand, also when the rest of the text is on the next line, and the compiler names
    // that character by its offset in the text
    @Test
    void thatJexlGivesTheLineAndColumnOfAnError() {
        String text = "${cast.toLong(lastPage) +}";
        ExpressionSyntaxException failure = assertThrows(ExpressionSyntaxException.class, () -> ExpressionCompiler.expression(text));
        JexlException.Parsing parsing = assertInstanceOf(JexlException.Parsing.class, failure.getCause());
        JexlInfo info = parsing.getInfo();
        assertEquals(1, info.getLine());
        assertEquals(23, info.getColumn());
        assertTrue(parsing.getMessage().endsWith("@1:23 parsing error in '+'"), parsing.getMessage());
        assertEquals(24, failure.start(), "the + after the ${ and the 22 characters before it");
        assertEquals(25, failure.end());

        ExpressionSyntaxException nextLine = assertThrows(ExpressionSyntaxException.class, () -> ExpressionCompiler.value("a +\n  * b"));
        JexlInfo nextLineInfo = assertInstanceOf(JexlException.Parsing.class, nextLine.getCause()).getInfo();
        assertEquals(1, nextLineInfo.getLine(), nextLineInfo.toString());
        assertEquals(3, nextLineInfo.getColumn(), nextLineInfo.toString());
        assertEquals(2, nextLine.start());
    }

    // core's compile of each example's plan finds nothing wrong: every text of every step, every query, and every
    // variable; the table holds each jq query and each regular expression of the plan once
    @Test
    void thatEveryExampleCompilesWithNoDiagnostic() throws IOException {
        for (Path document : documents()) {
            Specification specification = Specification.deserialize(Files.readString(document)).end();
            Plan plan = Plans.compile(specification).orElseThrow();
            CompiledPlan compiled = CompiledPlan.compile(plan, Map.of());
            String name = document.getFileName().toString();
            assertEquals(List.of(), compiled.diagnostics(), name);
            Set<String> jq = new TreeSet<>();
            Set<String> regex = new TreeSet<>();
            queries(plan.root(), jq, regex);
            assertEquals(jq, new TreeSet<>(compiled.queries().jqTexts()), name);
            assertEquals(regex, new TreeSet<>(compiled.queries().regexTexts()), name);
        }
    }

    // the jq queries and the regular expressions of a step and the steps under it
    static void queries(PlanStep step, Set<String> jq, Set<String> regex) {
        switch (step.node()) {
            case JqPath(String expression, _) -> jq.add(expression);
            case RegEx(_, String expression) -> regex.add(expression);
            default -> {
                // no query text of its own
            }
        }
        step.children().forEach(child -> queries(child, jq, regex));
    }

    // the variables an expression reads, each a dotted path as JEXL gives it
    static Set<String> variables(ParsedExpression parsed) {
        JexlScript script = (JexlScript) parsed.parsed();
        return script.getVariables().stream().map(path -> String.join(".", path)).collect(Collectors.toCollection(TreeSet::new));
    }

    // the texts of nodes and their parts, read from their record components
    static final class Texts {
        final Set<String> templates = new TreeSet<>();
        final Set<String> expressions = new TreeSet<>();

        void read(Object value) {
            switch (value) {
                case null -> {
                    // nothing to read
                }
                case JqPath _, XPath _ -> {
                    // a query's text is not a template, and a binding names a variable: neither holds an expression
                }
                case Template(String text) -> templates.add(text);
                case Expression(String text) -> expressions.add(text);
                case String text -> templates.add(text);
                case Map<?, ?> map -> map.forEach((key, entry) -> {
                    read(key);
                    read(entry);
                });
                case Collection<?> collection -> collection.forEach(this::read);
                case Record node -> components(node);
                default -> {
                    // an enum or a number holds no text
                }
            }
        }

        private void components(Record value) {
            for (RecordComponent component : value.getClass().getRecordComponents()) {
                try {
                    read(component.getAccessor().invoke(value));
                } catch (ReflectiveOperationException e) {
                    throw new IllegalStateException(e);
                }
            }
        }
    }
}
