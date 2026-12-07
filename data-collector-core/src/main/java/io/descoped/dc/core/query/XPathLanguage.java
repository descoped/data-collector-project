package io.descoped.dc.core.query;

import io.descoped.dc.api.model.FeatureVersion;
import io.descoped.dc.api.query.CompiledQuery;
import io.descoped.dc.api.query.QueryBinding;
import io.descoped.dc.api.query.QueryException;
import io.descoped.dc.api.query.QueryLanguage;
import io.descoped.dc.api.query.QuerySyntaxException;
import io.descoped.dc.core.document.XPathParser;
import org.w3c.dom.Document;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

import javax.xml.XMLConstants;
import javax.xml.namespace.NamespaceContext;
import javax.xml.namespace.QName;
import javax.xml.xpath.XPath;
import javax.xml.xpath.XPathConstants;
import javax.xml.xpath.XPathExpressionException;
import javax.xml.xpath.XPathFactory;
import javax.xml.xpath.XPathVariableResolver;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

/**
 * The query language {@code xpath}: it reads XML, parsed without namespaces, and a document with a DOCTYPE fails; its
 * prefixes and default namespace resolve with the declarations of the document it reads. As a split each node found is
 * an item, a document of its own. As a value an element gives its text, an attribute or a text node its value, and a
 * query that finds nothing fails. A binding gives a text as a string, a number as a number (XPath's numbers are
 * doubles) and a boolean as a boolean; any other value as its text, and {@code null} fails the query: XPath has no
 * null.
 * <p>
 * A compiled {@code javax.xml.xpath.XPathExpression} is not safe for threads and its prefixes resolve with the document
 * it reads, so a query is checked when it is compiled and compiled again each time it is evaluated.
 */
public final class XPathLanguage implements QueryLanguage {

    /**
     * The {@code Accept} of a request whose answer XPath reads, and of one whose answer {@code xml-items} reads.
     */
    public static final String ACCEPT = "application/xml, text/xml;q=0.9";

    /**
     * Creates the language; the service loader finds it.
     */
    public XPathLanguage() {
        // the language keeps no state
    }

    @Override
    public String name() {
        return "xpath";
    }

    @Override
    public String title() {
        return "XPath query";
    }

    @Override
    public FeatureVersion version() {
        return FeatureVersion.of(1);
    }

    @Override
    public String meaning() {
        return "An XPath 1.0 expression that reads the XML document at hand, parsed without namespaces; a"
                + " document with a DOCTYPE is refused.";
    }

    @Override
    public String gives() {
        return "As a split, each node found is an item, a document of its own whose root is that node. As"
                + " a value, text: the text of an element, or the value of an attribute or a text node; a"
                + " query that finds nothing fails.";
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

    // checked with any prefix and any variable taken as declared: the document an expression is evaluated on declares
    // its prefixes, and its bindings give its variables
    @Override
    public CompiledQuery compile(String text) {
        XPath xpath = XPathFactory.newInstance().newXPath();
        xpath.setNamespaceContext(AnyPrefix.INSTANCE);
        xpath.setXPathVariableResolver(name -> "");
        try {
            xpath.compile(text);
        } catch (XPathExpressionException e) {
            // the library says what is wrong, but not where
            Throwable cause = e.getCause() != null ? e.getCause() : e;
            throw new QuerySyntaxException(String.valueOf(cause.getMessage()), null, e);
        }
        return new Query(text);
    }

    @Override
    public boolean isItem(Object document) {
        return document instanceof Document;
    }

    @Override
    public Object parse(byte[] bytes) {
        return new XPathParser().deserialize(bytes);
    }

    @Override
    public byte[] serialize(Object item) {
        return new XPathParser().serialize(item);
    }

    @Override
    public String contentType() {
        return "application/xml";
    }

    @Override
    public String accept() {
        return ACCEPT;
    }

    // a checked XPath query, compiled again for each evaluation
    private record Query(String text) implements CompiledQuery {

        @Override
        public List<?> split(Object document, List<QueryBinding> bindings) {
            return evaluate(this, (Document) document, bindings, XPathConstants.NODESET, (NodeList nodes) -> {
                List<Document> parts = new ArrayList<>(nodes.getLength());
                for (int i = 0; i < nodes.getLength(); i++) {
                    parts.add(part(nodes.item(i)));
                }
                return parts;
            });
        }

        @Override
        public Object value(Object document, List<QueryBinding> bindings) {
            return evaluate(this, (Document) document, bindings, XPathConstants.NODE,
                    (Node node) -> switch (node.getNodeType()) {
                        case Node.ELEMENT_NODE -> node.getTextContent();
                        case Node.ATTRIBUTE_NODE, Node.TEXT_NODE -> node.getNodeValue();
                        default -> throw new QueryException("XPath expression " + text()
                                + " found a node that has no value");
                    });
        }

        @Override
        public String toString() {
            return "XPath query";
        }
    }

    // a node of a document as a document of its own
    private static Document part(Node node) {
        Document part = XPathParser.createDocumentBuilder().newDocument();
        part.appendChild(part.importNode(node, true));
        return part;
    }

    // compiled for each evaluation: a compiled expression is not safe for threads, and its prefixes resolve with the
    // document; the text was checked when it was compiled
    private static <R, T> T evaluate(Query query, Document document, List<QueryBinding> bindings, QName type,
                                     Function<R, T> converter) {
        try {
            XPath xpath = XPathFactory.newInstance().newXPath();
            xpath.setNamespaceContext(new DocumentNamespaces(document));
            xpath.setXPathVariableResolver(resolver(bindings));
            @SuppressWarnings("unchecked") // the result is of the type asked for
            R result = (R) xpath.compile(query.text()).evaluate(document, type);
            if (result == null) {
                // the document is content: it never goes into a message, which reaches logs and the health output
                throw new QueryException(String.format("XPath expression %s returned null", query.text()));
            }
            return converter.apply(result);
        } catch (XPathExpressionException e) {
            // the engine's message may show a value of the document: its class alone, and not as the cause
            throw new QueryException(String.format("XPath expression %s could not be evaluated: %s", query.text(),
                    e.getClass().getSimpleName()));
        }
    }

    // the variable resolver of a query: its bound values, as XPath reads them; a variable that is not bound resolves
    // to null, which XPath refuses
    private static XPathVariableResolver resolver(List<QueryBinding> bindings) {
        Map<String, Object> values = new LinkedHashMap<>();
        for (QueryBinding binding : bindings) {
            if (binding.value() == null) {
                throw new QueryException("The binding $" + binding.name() + " of the XPath query is the variable "
                        + binding.variable() + ", which is null: XPath has no null");
            }
            values.put(binding.name(), xpath(binding.value()));
        }
        return (QName name) -> name.getNamespaceURI().isEmpty() ? values.get(name.getLocalPart()) : null;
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

    // a namespace context in which every prefix is declared
    private static final class AnyPrefix implements NamespaceContext {

        static final AnyPrefix INSTANCE = new AnyPrefix();

        @Override
        public String getNamespaceURI(String prefix) {
            return prefix.equals(XMLConstants.DEFAULT_NS_PREFIX) ? XMLConstants.NULL_NS_URI : "urn:any:" + prefix;
        }

        @Override
        public String getPrefix(String namespaceURI) {
            return null;
        }

        @Override
        public Iterator<String> getPrefixes(String namespaceURI) {
            return Collections.emptyIterator();
        }
    }
}
