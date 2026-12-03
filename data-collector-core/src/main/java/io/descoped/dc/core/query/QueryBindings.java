package io.descoped.dc.core.query;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.BigIntegerNode;
import com.fasterxml.jackson.databind.node.BooleanNode;
import com.fasterxml.jackson.databind.node.DecimalNode;
import com.fasterxml.jackson.databind.node.DoubleNode;
import com.fasterxml.jackson.databind.node.FloatNode;
import com.fasterxml.jackson.databind.node.IntNode;
import com.fasterxml.jackson.databind.node.LongNode;
import com.fasterxml.jackson.databind.node.NullNode;
import com.fasterxml.jackson.databind.node.TextNode;
import io.descoped.dc.api.handler.QueryException;
import net.thisptr.jackson.jq.BuiltinFunctionLoader;
import net.thisptr.jackson.jq.Scope;

import javax.xml.namespace.QName;
import javax.xml.xpath.XPathVariableResolver;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * The values a query's bindings give it: each binding names a variable of the run, and the query reads the variable's
 * value as {@code $name}, typed. In jq a text is a string, a number a number, a boolean a boolean, a
 * {@link JsonNode} itself and {@code null} JSON's null. In XPath a text is a string, a number a number (XPath's
 * numbers are doubles) and a boolean a boolean; XPath has no null. Any other value is its text in both. A binding
 * whose variable the run has not set, and in XPath one whose variable is {@code null}, fails the evaluation
 * ({@link QueryException}) with a message that names the binding and the variable, never a value.
 */
public final class QueryBindings {

    // jq's built-in functions; read only once loaded, so the threads of every run share it (jackson-jq's own rule)
    private static final Scope JQ_ROOT = Scope.newEmptyScope();

    static {
        BuiltinFunctionLoader.getInstance().loadFunctions(QueryCompiler.JQ_VERSION, JQ_ROOT);
    }

    private QueryBindings() {
    }

    /**
     * The scope a jq query is applied in: jq's built-in functions, and the bound variables of the run.
     *
     * @param bindings  the query's bindings: a name in the query to the name of a variable of the run
     * @param variables the run's variables
     * @return a new scope, for one evaluation
     * @throws QueryException if a bound variable is not set
     */
    public static Scope jq(Map<String, String> bindings, Map<String, Object> variables) {
        Scope scope = Scope.newChildScope(JQ_ROOT);
        bindings.forEach((name, variable) -> scope.setValue(name, json(value("jq", name, variable, variables))));
        return scope;
    }

    /**
     * The variable resolver of an XPath query: the bound variables of the run, read when it is made.
     *
     * @param bindings  the query's bindings: a name in the query to the name of a variable of the run
     * @param variables the run's variables
     * @return the resolver; a variable that is not bound resolves to {@code null}, which XPath refuses
     * @throws QueryException if a bound variable is not set or is {@code null}
     */
    public static XPathVariableResolver xpath(Map<String, String> bindings, Map<String, Object> variables) {
        Map<String, Object> values = new LinkedHashMap<>();
        bindings.forEach((name, variable) -> {
            Object value = value("XPath", name, variable, variables);
            if (value == null) {
                throw new QueryException("The binding $" + name + " of the XPath query is the variable " + variable
                        + ", which is null: XPath has no null");
            }
            values.put(name, xpath(value));
        });
        return (QName name) -> name.getNamespaceURI().isEmpty() ? values.get(name.getLocalPart()) : null;
    }

    // the value of a bound variable, which the run must have set
    private static Object value(String language, String name, String variable, Map<String, Object> variables) {
        if (!variables.containsKey(variable)) {
            throw new QueryException("The binding $" + name + " of the " + language + " query is the variable "
                    + variable + ", which the run has not set");
        }
        return variables.get(variable);
    }

    // a value as jq reads it
    private static JsonNode json(Object value) {
        return switch (value) {
            case null -> NullNode.getInstance();
            case JsonNode node -> node;
            case String text -> TextNode.valueOf(text);
            case Boolean bool -> BooleanNode.valueOf(bool);
            case Integer number -> IntNode.valueOf(number);
            case Long number -> LongNode.valueOf(number);
            case Short number -> IntNode.valueOf(number);
            case Byte number -> IntNode.valueOf(number);
            case Double number -> DoubleNode.valueOf(number);
            case Float number -> FloatNode.valueOf(number);
            case BigInteger number -> BigIntegerNode.valueOf(number);
            case BigDecimal number -> DecimalNode.valueOf(number);
            case Number number -> DoubleNode.valueOf(number.doubleValue());
            default -> TextNode.valueOf(value.toString());
        };
    }

    // a value as XPath reads it
    private static Object xpath(Object value) {
        return switch (value) {
            case String text -> text;
            case Boolean bool -> bool;
            case Number number -> number.doubleValue();
            default -> value.toString();
        };
    }
}
