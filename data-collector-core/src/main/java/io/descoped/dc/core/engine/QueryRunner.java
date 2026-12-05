package io.descoped.dc.core.engine;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.descoped.dc.api.handler.DocumentParserFeature;
import io.descoped.dc.api.handler.QueryException;
import io.descoped.dc.api.model.Eval;
import io.descoped.dc.api.model.LanguageQuery;
import io.descoped.dc.api.model.Query;
import io.descoped.dc.api.model.ResponseBody;
import io.descoped.dc.api.model.StreamFormat;
import io.descoped.dc.api.model.StreamItems;
import io.descoped.dc.core.document.JqPathParser;
import io.descoped.dc.core.document.JsonTokenParser;
import io.descoped.dc.core.document.XPathParser;
import io.descoped.dc.core.document.XmlTokenParser;
import io.descoped.dc.core.el.ValueText;
import io.descoped.dc.core.query.CompiledQueries;
import io.descoped.dc.core.query.QueryBindings;
import net.thisptr.jackson.jq.JsonQuery;
import net.thisptr.jackson.jq.exception.JsonQueryException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.w3c.dom.Document;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

import javax.xml.namespace.QName;
import javax.xml.xpath.XPath;
import javax.xml.xpath.XPathConstants;
import javax.xml.xpath.XPathExpressionException;
import javax.xml.xpath.XPathFactory;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.regex.Matcher;

/**
 * Evaluates the queries of the model on a document, as a value, as text or as a list of parts. A value keeps its
 * type: in jq a whole number is a {@code Long} and any other number a {@code BigDecimal}, a boolean a
 * {@code Boolean}, a string a {@code String} and JSON's null {@code null}, while an object or an array gives
 * {@code null}; XPath, regex and {@code body} give text; an expression gives its value with its type. As text a value
 * is written as {@link ValueText} writes it. A failure never shows the document or the text of a query, which may
 * hold a secret, except where a failure names the query's text.
 */
final class QueryRunner {

    private static final Logger LOG = LoggerFactory.getLogger(QueryRunner.class);
    private static final String JQ = "jq";
    private static final String XPATH = "xpath";
    private static final String REGEX = "regex";
    private static final String NOT_A_LIST = "queryList is not supported!";

    private final CompiledQueries queries;
    private final Expressions expressions;

    QueryRunner(CompiledQueries queries, Expressions expressions) {
        this.queries = queries;
        this.expressions = expressions;
    }

    /**
     * The result of a query as a value, with its type.
     *
     * @param query     the query
     * @param document  the document it reads
     * @param response  the body of the response in scope, which {@code body} reads
     * @param variables the variables, which bindings and expressions read
     * @return the value, or {@code null}
     */
    Object value(Query query, Doc document, byte[] response, Map<String, Object> variables) {
        return switch (query) {
            case LanguageQuery language -> switch (language.language()) {
                case JQ -> jqValue(language, document, variables);
                case XPATH -> xpathText(language, document, variables);
                case REGEX -> regex(language, document, response, variables);
                default -> throw new QueryException("No query language " + language.language());
            };
            case Eval eval -> eval(eval, document, response, variables);
            case ResponseBody _ -> new String(response, StandardCharsets.UTF_8);
            case StreamItems _ -> throw new QueryException("An item stream gives no value");
        };
    }

    /**
     * The result of a query as text: its value written as {@link ValueText} writes it.
     *
     * @param query     the query
     * @param document  the document it reads
     * @param response  the body of the response in scope, which {@code body} reads
     * @param variables the variables, which bindings and expressions read
     * @return the text, or {@code null}
     */
    String text(Query query, Doc document, byte[] response, Map<String, Object> variables) {
        return ValueText.of(value(query, document, response, variables));
    }

    /**
     * The parts a query splits a document into, each a parsed part.
     *
     * @param query     the query
     * @param document  the document
     * @param variables the variables, which bindings read
     * @return the parts
     */
    List<?> list(Query query, Doc document, Map<String, Object> variables) {
        if (query instanceof LanguageQuery language && JQ.equals(language.language())) {
            return jqList(language, document, variables);
        }
        if (query instanceof LanguageQuery language && XPATH.equals(language.language())) {
            return xpathList(language, document, variables);
        }
        throw new UnsupportedOperationException(NOT_A_LIST);
    }

    /**
     * The parser of the parts a split query gives.
     *
     * @param split the split query
     * @return the parser
     */
    static DocumentParserFeature parser(Query split) {
        return switch (split) {
            case LanguageQuery language when JQ.equals(language.language()) -> new JqPathParser();
            case LanguageQuery language when XPATH.equals(language.language()) -> new XPathParser();
            case StreamItems items when items.format() == StreamFormat.JSON -> new JsonTokenParser();
            case StreamItems _ -> new XmlTokenParser();
            // the query is named by its kind only: its text may hold a secret
            default -> throw new IllegalStateException("No document parser for a split of the kind "
                    + (split instanceof LanguageQuery language ? language.language() : split.getClass().getSimpleName()));
        };
    }

    // jq reads an object: the document's own node, or its bytes parsed
    private static ObjectNode jqObject(Doc document) {
        Object node = document.node();
        if (node instanceof ObjectNode objectNode) {
            return objectNode;
        }
        if (node == null) {
            return (ObjectNode) new JqPathParser().deserialize(document.bytes());
        }
        throw new IllegalArgumentException("Param value not supported [" + node.getClass().getSimpleName() + "]");
    }

    private List<JsonNode> jqList(LanguageQuery query, Doc document, Map<String, Object> variables) {
        try {
            ObjectNode json = jqObject(document);
            if (json.isEmpty()) {
                return List.of();
            }
            List<JsonNode> result = new ArrayList<>();
            jq(query).apply(QueryBindings.jq(query.bindings(), variables), json, result::add);
            return result;
        } catch (JsonQueryException e) {
            throw new RuntimeException(e);
        }
    }

    private Object jqValue(LanguageQuery query, Doc document, Map<String, Object> variables) {
        JsonNode json = null;
        try {
            json = document.node() instanceof JsonNode node ? node : jqObject(document);
            List<JsonNode> result = new ArrayList<>();
            jq(query).apply(QueryBindings.jq(query.bindings(), variables), json, result::add);
            return result.isEmpty() ? null : literal(query, result.getFirst());
        } catch (JsonQueryException e) {
            // the document may hold a token, and jq's message may show a value from it: the message gives the kind
            // and size of the document, and jq's own message goes to DEBUG
            if (LOG.isDebugEnabled()) {
                LOG.debug("jq error with query \"{}\": {}", query.text(), e.getMessage());
            }
            String size = json == null ? "none" : json.getNodeType() + " of " + json.size() + " elements";
            throw new IllegalStateException(e.getClass().getSimpleName() + " => Error with query: \"" + query.text()
                    + "\" on data: " + size);
        }
    }

    // a number, a text and a boolean give their value, a null gives null, and any other kind gives null, logged
    private static Object literal(LanguageQuery query, JsonNode node) {
        return switch (node.getNodeType()) {
            case NUMBER -> number(node);
            case STRING -> node.asText();
            case BOOLEAN -> node.booleanValue();
            case NULL -> null;
            default -> {
                if (LOG.isErrorEnabled()) {
                    LOG.error("Expression: '{}' caused failure. Node-type {} is not a value: the query gives null",
                            query.text(), node.getNodeType());
                }
                yield null;
            }
        };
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

    private JsonQuery jq(LanguageQuery query) {
        return queries.jq(query.text());
    }

    // XPath reads an XML document: the document's own, or its bytes parsed
    private static Document xml(Doc document) {
        if (document.node() instanceof Document xml) {
            return xml;
        }
        return (Document) new XPathParser().deserialize(document.bytes());
    }

    private static List<Document> xpathList(LanguageQuery query, Doc document, Map<String, Object> variables) {
        return xpath(query, xml(document), variables, XPathConstants.NODESET, (NodeList nodes) -> {
            List<Document> parts = new ArrayList<>(nodes.getLength());
            for (int i = 0; i < nodes.getLength(); i++) {
                parts.add(part(nodes.item(i)));
            }
            return parts;
        });
    }

    private static String xpathText(LanguageQuery query, Doc document, Map<String, Object> variables) {
        return xpath(query, xml(document), variables, XPathConstants.NODE, (Node node) -> switch (node.getNodeType()) {
            case Node.ELEMENT_NODE -> node.getTextContent();
            case Node.ATTRIBUTE_NODE, Node.TEXT_NODE -> node.getNodeValue();
            default -> throw new IllegalArgumentException("Node-type not supported!");
        });
    }

    // a node of a document as a document of its own
    static Document part(Node node) {
        Document part = XPathParser.createDocumentBuilder().newDocument();
        part.appendChild(part.importNode(node, true));
        return part;
    }

    // compiled for each evaluation: a compiled expression is not safe for threads, and its prefixes resolve with the
    // document; the text was checked when the worker was built
    private static <R, T> T xpath(LanguageQuery query, Document document, Map<String, Object> variables, QName type,
                                  Function<R, T> converter) {
        try {
            XPath xpath = XPathFactory.newInstance().newXPath();
            xpath.setNamespaceContext(new DocumentNamespaces(document));
            xpath.setXPathVariableResolver(QueryBindings.xpath(query.bindings(), variables));
            @SuppressWarnings("unchecked") // the result is of the type asked for
            R result = (R) xpath.compile(query.text()).evaluate(document, type);
            if (result == null) {
                // the document is content: it never goes into a message, which reaches logs and the health output
                throw new IllegalArgumentException(String.format("XPath expression %s returned null", query.text()));
            }
            return converter.apply(result);
        } catch (XPathExpressionException e) {
            throw new IllegalArgumentException(String.format("XPath expression %s could not be evaluated", query.text()), e);
        }
    }

    // group 0 of the first match in the text its input gives, or null
    private String regex(LanguageQuery query, Doc document, byte[] response, Map<String, Object> variables) {
        String input = text(query.input(), document, response, variables);
        Matcher matcher = queries.regex(query.text()).matcher(input);
        return matcher.find() ? matcher.group(0) : null;
    }

    // the expression's value, with its type, in the scope of the variables and, with an input, the input's value
    // under its name
    private Object eval(Eval eval, Doc document, byte[] response, Map<String, Object> variables) {
        Map<String, Object> scope = variables;
        if (eval.input() != null) {
            scope = new LinkedHashMap<>(variables);
            scope.put(eval.bind(), value(eval.input(), document, response, variables));
        }
        return expressions.expression(Expressions.text(eval.expression())).value(expressions.scope(scope));
    }
}
