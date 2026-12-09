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
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.fasterxml.jackson.databind.node.TextNode;
import io.descoped.dc.api.model.FeatureVersion;
import io.descoped.dc.api.query.CompiledQuery;
import io.descoped.dc.api.query.QueryBinding;
import io.descoped.dc.api.query.QueryException;
import io.descoped.dc.api.query.QueryLanguage;
import io.descoped.dc.api.query.QuerySyntaxException;
import io.descoped.dc.core.document.JqPathParser;
import io.descoped.dc.core.document.ParseFailure;
import io.descoped.dc.core.security.Masking;
import net.thisptr.jackson.jq.BuiltinFunctionLoader;
import net.thisptr.jackson.jq.JsonQuery;
import net.thisptr.jackson.jq.Scope;
import net.thisptr.jackson.jq.Version;
import net.thisptr.jackson.jq.Versions;
import net.thisptr.jackson.jq.exception.JsonQueryException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The query language {@code jq} (jackson-jq, the jq 1.6 function set): it reads JSON. A document read from its bytes
 * must be an object at the top. As a split every result is an item, a JSON node; as a value the first result is used:
 * a whole number that a long holds is a {@code Long}, any other finite number a {@code BigDecimal} and one that is not
 * finite a {@code Double}, a string a {@code String}, a boolean a {@code Boolean} and JSON's null {@code null}, while an
 * object or an array gives {@code null}. A binding gives a text as a string, a number as a number, a boolean as a
 * boolean, a JSON node as itself and {@code null} as JSON's null; any other value as its text.
 */
public final class JqLanguage implements QueryLanguage {

    private static final Logger LOG = LoggerFactory.getLogger(JqLanguage.class);
    // the jq language the queries are compiled for
    private static final Version JQ_VERSION = Versions.JQ_1_6;
    // jq's built-in functions; read only once loaded, so the threads of every run share it (jackson-jq's own rule)
    private static final Scope JQ_ROOT = Scope.newEmptyScope();
    // where jq's parser and lexer say they found a problem
    private static final Pattern JQ_POSITION = Pattern.compile("at line (\\d+), column (\\d+)");
    private static final String JQ_END = "Encountered \"<EOF>\"";
    // what a failure says a document is when there is none
    private static final String NOTHING = "nothing";

    static {
        BuiltinFunctionLoader.getInstance().loadFunctions(JQ_VERSION, JQ_ROOT);
    }

    /**
     * Creates the language; the service loader finds it.
     */
    public JqLanguage() {
        // the language keeps no state
    }

    @Override
    public String name() {
        return "jq";
    }

    @Override
    public String title() {
        return "jq query";
    }

    @Override
    public FeatureVersion version() {
        return FeatureVersion.of(1);
    }

    @Override
    public String meaning() {
        return "A jq program, as jackson-jq reads it with the function set of jq 1.6, that reads the JSON"
                + " document at hand; the document is a JSON object at the top, and json-items splits an"
                + " array.";
    }

    @Override
    public String gives() {
        return "As a split, each result is an item. As a value, the first result: a whole number as a"
                + " whole number (also one written 2.0), any other number as a decimal, a boolean as a"
                + " boolean, a string as text, and null, an object or an array as nothing.";
    }

    @Override
    public boolean readsInput() {
        return false;
    }

    @Override
    public boolean takesBindings() {
        return true;
    }

    @Override
    public boolean splits() {
        return true;
    }

    @Override
    public CompiledQuery compile(String text) {
        try {
            return new Query(text, JsonQuery.compile(text, JQ_VERSION));
        } catch (JsonQueryException e) {
            // the parser's message is a line with the problem and its place, then the tokens it expected
            Throwable cause = e.getCause() != null ? e.getCause() : e;
            String problem = String.valueOf(cause.getMessage()).lines().findFirst().orElse("").strip();
            throw new QuerySyntaxException(problem, range(text, problem), e);
        }
    }

    @Override
    public boolean isItem(Object document) {
        return document instanceof JsonNode;
    }

    // a document read from its bytes is an object at the top: an array at the top, or no JSON, fails with its size and
    // its kind, and Jackson's failure by its class and where it is, never its message, which shows a token of the
    // document, and never as the cause
    @Override
    public Object parse(byte[] bytes) {
        JsonNode document;
        try {
            document = (JsonNode) new JqPathParser().deserialize(bytes);
        } catch (RuntimeException e) {
            throw new QueryException("Error parsing " + Masking.body(bytes, contentType()) + ": "
                    + ParseFailure.of(e.getCause() instanceof IOException read ? read : e));
        }
        if (!(document instanceof ObjectNode object)) {
            throw new QueryException("A jq query reads a JSON object at the top of a document: "
                    + Masking.body(bytes, contentType()) + " is " + (document == null ? NOTHING
                    : document.getNodeType().name().toLowerCase(Locale.ROOT)));
        }
        return object;
    }

    @Override
    public byte[] serialize(Object item) {
        return new JqPathParser().serialize(item);
    }

    @Override
    public String contentType() {
        return "application/json";
    }

    // a compiled jq query, immutable and safe for threads
    private record Query(String text, JsonQuery query) implements CompiledQuery {

        @Override
        public List<?> split(Object document, List<QueryBinding> bindings) {
            if (!(document instanceof ObjectNode json)) {
                throw new QueryException("A jq query splits a JSON object, not "
                        + (document == null ? NOTHING : document.getClass().getSimpleName()));
            }
            if (json.isEmpty()) {
                return List.of();
            }
            try {
                List<JsonNode> result = new ArrayList<>();
                query.apply(scope(bindings), json, result::add);
                return result;
            } catch (JsonQueryException e) {
                throw failure(e, json);
            }
        }

        @Override
        public Object value(Object document, List<QueryBinding> bindings) {
            if (!(document instanceof JsonNode json)) {
                throw new QueryException("A jq query reads JSON, not "
                        + (document == null ? NOTHING : document.getClass().getSimpleName()));
            }
            try {
                List<JsonNode> result = new ArrayList<>();
                query.apply(scope(bindings), json, result::add);
                return result.isEmpty() ? null : literal(result.getFirst());
            } catch (JsonQueryException e) {
                throw failure(e, json);
            }
        }

        // the document may hold a token, and jq's message may show a value from it: the failure gives jq's exception
        // by its class, and the kind and size of the document, never jq's message and never jq's exception as the
        // cause; a dry run shows an author the values a query reads
        private QueryException failure(JsonQueryException e, JsonNode json) {
            return new QueryException(e.getClass().getSimpleName() + " => Error with query: \"" + text
                    + "\" on data: " + json.getNodeType() + " of " + json.size() + " elements");
        }

        // a number, a text and a boolean give their value, a null gives null, and any other kind gives null, logged
        private Object literal(JsonNode node) {
            return switch (node.getNodeType()) {
                case NUMBER -> number(node);
                case STRING -> node.asText();
                case BOOLEAN -> node.booleanValue();
                case NULL -> null;
                default -> {
                    if (LOG.isErrorEnabled()) {
                        LOG.error("Expression: '{}' caused failure. Node-type {} is not a value: the query gives null",
                                text, node.getNodeType());
                    }
                    yield null;
                }
            };
        }

        @Override
        public String toString() {
            return "jq query";
        }
    }

    // a whole number that a long holds is a Long, any other finite number a BigDecimal, and one that is not finite,
    // which jq can compute, a Double
    private static Object number(JsonNode node) {
        boolean whole = node.isIntegralNumber() || node.canConvertToExactIntegral();
        if (whole && node.canConvertToLong()) {
            return node.longValue();
        }
        if ((node.isDouble() || node.isFloat()) && !Double.isFinite(node.doubleValue())) {
            return node.doubleValue();
        }
        return node.decimalValue();
    }

    // the scope a query is applied in: jq's built-in functions, and the bound variables of the run
    private static Scope scope(List<QueryBinding> bindings) {
        Scope scope = Scope.newChildScope(JQ_ROOT);
        bindings.forEach(binding -> scope.setValue(binding.name(), json(binding.value())));
        return scope;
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

    // the character at the line and the column jq gives, or the end of the text when the problem is that it ended
    private static QuerySyntaxException.Range range(String text, String problem) {
        if (problem.startsWith(JQ_END)) {
            return new QuerySyntaxException.Range(text.length(), text.length());
        }
        Matcher position = JQ_POSITION.matcher(problem);
        if (!position.find()) {
            return null;
        }
        int line = Integer.parseInt(position.group(1));
        int column = Integer.parseInt(position.group(2));
        int offset = 0;
        for (int at = 1; at < line && offset >= 0; at++) {
            offset = nextLine(text, offset);
        }
        if (offset < 0 || offset + column - 1 >= text.length()) {
            return null;
        }
        return new QuerySyntaxException.Range(offset + column - 1, offset + column);
    }

    // the offset of the line after the one at the offset, as jq's parser counts lines (\n, \r or \r\n), or -1
    private static int nextLine(String text, int offset) {
        for (int at = offset; at < text.length(); at++) {
            char c = text.charAt(at);
            if (c == '\n') {
                return at + 1;
            }
            if (c == '\r') {
                return at + 1 < text.length() && text.charAt(at + 1) == '\n' ? at + 2 : at + 1;
            }
        }
        return -1;
    }
}
