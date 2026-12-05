package io.descoped.dc.core.el;

import io.descoped.dc.api.model.Cursor;
import io.descoped.dc.api.model.Expression;
import io.descoped.dc.api.model.LanguageQuery;
import io.descoped.dc.api.model.Literal;
import io.descoped.dc.api.model.Specification;
import io.descoped.dc.api.model.Template;
import io.descoped.dc.core.SpecificationSource;
import io.descoped.dc.core.compile.CompiledModel;
import org.apache.commons.jexl3.JexlException;
import org.apache.commons.jexl3.JexlInfo;
import org.apache.commons.jexl3.JexlScript;
import org.junit.jupiter.api.Test;

import java.lang.reflect.RecordComponent;
import java.nio.file.Path;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Every expression the example specifications use, read into the model, parses with the sandbox's engine and
 * features, and the compile of each example's model finds nothing wrong; JEXL gives the variables each one reads, and
 * the line and the column of the error of one that does not parse. The count of distinct expressions makes a new
 * example, or a changed one, show up here.
 * <p>
 * The texts are those of the model's records: every template and every expression of the functions, the headers, the
 * variables and the identities, and the variable of each cursor, which is read as an expression; a jq or an XPath
 * query's text is not a template and holds none. A template gives each
 * expression the template scanner finds in it; an expression gives its first one, or its whole text when it holds
 * none, as it is evaluated.
 */
class ExampleExpressionsTest {

    // the JEXL texts of every example, each with the parsed expression the compiler made of it
    static Map<String, ParsedExpression> exampleExpressions() {
        Map<String, ParsedExpression> found = new TreeMap<>();
        for (Path document : SpecificationSource.documents()) {
            Texts texts = new Texts();
            texts.read(SpecificationSource.model(document));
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
    static final int DISTINCT_EXPRESSIONS = 68;

    @Test
    void thatEveryExampleExpressionParses() {
        Map<String, ParsedExpression> expressions = exampleExpressions();
        // a text whose expression does not parse would not have compiled
        expressions.forEach((text, parsed) -> assertNotNull(parsed.parsed(), text));
        assertEquals(DISTINCT_EXPRESSIONS, expressions.size(), () -> String.join("\n", expressions.keySet()));
    }

    // a method call ends a path (cast.toLong(...) reads cast), and a quoted key is a segment (ENV.'a.b' reads ENV and a.b)
    @Test
    void thatJexlGivesTheVariablesAnExpressionReads() {
        Map<String, ParsedExpression> expressions = exampleExpressions();
        expressions.forEach((text, parsed) -> assertFalse(variables(parsed).isEmpty(), text));
        assertEquals(Set.of("position"), variables(expressions.get("position")));
        assertEquals(Set.of("cast", "contentStream"),
                variables(expressions.get("cast.toLong(contentStream.lastOrInitialPosition(0)) + 1")));
        assertEquals(Set.of("fromStartPosition", "updateId"),
                variables(expressions.get("fromStartPosition == 1 ? updateId : fromStartPosition")));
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

    // the compile of each example's model finds nothing wrong: every text of every step, every query, and every
    // variable; the table holds each query of the model once, by its language
    @Test
    void thatEveryExampleCompilesWithNoDiagnostic() {
        for (Path document : SpecificationSource.documents()) {
            Specification model = SpecificationSource.model(document);
            CompiledModel compiled = CompiledModel.compile(model);
            String name = document.getFileName().toString();
            assertEquals(List.of(), compiled.diagnostics(), name);
            Texts texts = new Texts();
            texts.read(model);
            for (String language : List.of("jq", "xpath", "regex", "css")) {
                assertEquals(texts.queries.getOrDefault(language, Set.of()),
                        new TreeSet<>(compiled.queries().texts(language)), name + " " + language);
            }
        }
    }

    // the variables an expression reads, each a dotted path as JEXL gives it
    static Set<String> variables(ParsedExpression parsed) {
        JexlScript script = (JexlScript) parsed.parsed();
        return script.getVariables().stream().map(path -> String.join(".", path)).collect(Collectors.toCollection(TreeSet::new));
    }

    // the texts of the records of a model: its templates, its expressions, and the text of each query by its language
    static final class Texts {
        final Set<String> templates = new TreeSet<>();
        final Set<String> expressions = new TreeSet<>();
        final Map<String, Set<String>> queries = new TreeMap<>();

        void read(Object value) {
            switch (value) {
                case null -> {
                    // nothing to read
                }
                case Template(String text) -> templates.add(text);
                // an expression of the model is the source of a ${...}, as the compile reads it
                case Expression(String text) -> expressions.add("${" + text + "}");
                // a literal is a number or a boolean: it holds no expression
                case Literal _ -> {
                    // nothing to read
                }
                // the cursor's variable is read as an expression, as the compile reads it
                case Cursor(String _, String variable) -> expressions.add("${" + variable + "}");
                case LanguageQuery query -> {
                    // a query's text is not a template, and a binding names a variable: neither holds an expression
                    queries.computeIfAbsent(query.language(), _ -> new TreeSet<>()).add(query.text());
                    read(query.input());
                }
                case Map<?, ?> map -> map.values().forEach(this::read);
                case Collection<?> collection -> collection.forEach(this::read);
                case Record part -> components(part);
                default -> {
                    // a name, an enum or a number holds no text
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
