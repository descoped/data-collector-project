package io.descoped.dc.core.el;

import io.descoped.dc.api.Specification;
import io.descoped.dc.api.node.Expression;
import io.descoped.dc.api.node.NodeWalker;
import io.descoped.dc.api.node.Template;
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
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Every expression the example specifications use, read through the model, parses with the sandbox's engine and
 * features; JEXL gives the variables each one reads, and the line and the column of the error of one that does not
 * parse. The count of distinct expressions makes a new example, or a changed one, show up here.
 * <p>
 * The texts are those of the nodes the start function reaches ({@link NodeWalker}) and of their parts, and the
 * specification's variables and identities: each template, each expression, each text in a map and each query's text.
 * A template, a map's text and a query's text give each expression the template scanner finds in them; an expression
 * gives its first one, or its whole text when it holds none, as it is evaluated.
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
    static final int DISTINCT_EXPRESSIONS = 63;

    @Test
    void thatEveryExampleExpressionParses() throws IOException {
        Map<String, ParsedExpression> expressions = exampleExpressions();
        expressions.forEach((text, parsed) -> assertNull(parsed.failure(), () -> text + ": " + parsed.failure()));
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

    // the text is an example's with its last operand missing; JEXL's message starts with the Java caller that parsed
    // it, then the line and the column in the expression, of the operator that lacks its operand: also when the rest
    // of the text is on the next line
    @Test
    void thatJexlGivesTheLineAndColumnOfAnError() {
        RuntimeException failure = ExpressionCompiler.expression("${cast.toLong(lastPage) +}").parsed().failure();
        JexlException.Parsing parsing = assertInstanceOf(JexlException.Parsing.class, failure);
        JexlInfo info = parsing.getInfo();
        assertEquals(1, info.getLine());
        assertEquals(23, info.getColumn());
        assertTrue(parsing.getMessage().endsWith("@1:23 parsing error in '+'"), parsing.getMessage());

        JexlInfo nextLine = assertInstanceOf(JexlException.Parsing.class,
                ExpressionCompiler.expression("a +\n  * b").parsed().failure()).getInfo();
        assertEquals(1, nextLine.getLine(), nextLine.toString());
        assertEquals(3, nextLine.getColumn(), nextLine.toString());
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
