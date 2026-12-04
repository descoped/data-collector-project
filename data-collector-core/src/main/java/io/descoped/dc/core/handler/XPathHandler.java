package io.descoped.dc.core.handler;

import io.descoped.dc.api.handler.DocumentParserFeature;
import io.descoped.dc.api.node.XPath;
import io.descoped.dc.api.plan.PlanStep;
import io.descoped.dc.core.query.QueryBindings;
import io.descoped.dc.core.document.XPathParser;
import org.w3c.dom.Document;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

import javax.xml.XMLConstants;
import javax.xml.namespace.NamespaceContext;
import javax.xml.namespace.QName;
import javax.xml.xpath.XPathExpressionException;
import javax.xml.xpath.XPathFactory;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Iterator;
import java.util.List;
import java.util.function.Function;

import static javax.xml.xpath.XPathConstants.NODE;
import static javax.xml.xpath.XPathConstants.NODESET;
import static org.w3c.dom.Node.ATTRIBUTE_NODE;
import static org.w3c.dom.Node.CDATA_SECTION_NODE;
import static org.w3c.dom.Node.DOCUMENT_FRAGMENT_NODE;
import static org.w3c.dom.Node.DOCUMENT_NODE;
import static org.w3c.dom.Node.DOCUMENT_TYPE_NODE;
import static org.w3c.dom.Node.ELEMENT_NODE;
import static org.w3c.dom.Node.ENTITY_NODE;
import static org.w3c.dom.Node.ENTITY_REFERENCE_NODE;
import static org.w3c.dom.Node.NOTATION_NODE;
import static org.w3c.dom.Node.PROCESSING_INSTRUCTION_NODE;
import static org.w3c.dom.Node.TEXT_NODE;

/**
 * Executes an {@code XPath} query: evaluates the node's XPath expression, with its bindings set to the values of the
 * run's variables ({@link QueryBindings}), on an XML document given as a {@code Document}, bytes or a string. A list
 * or an object result is given as documents, one
 * per node; a string literal is the text of an element, or the value of an attribute or a text node.
 */
public class XPathHandler extends AbstractQueryHandler<XPath> {

    private final XPathFactory xpathFactory;
    private final DocumentParserFeature parser;

    /**
     * Creates the handler of a plan step.
     *
     * @param step the step to execute, whose node is of the handler's type
     */
    public XPathHandler(PlanStep step) {
        super(step);
        parser = Queries.parserFor(node.getClass());
        xpathFactory = XPathFactory.newInstance();
    }

    static Document convertNodeToDocument(Node node) {
        Document doc = XPathParser.createDocumentBuilder().newDocument();
        Node importNode = doc.importNode(node, true);
        doc.appendChild(importNode);
        return doc;
    }

    <QUERY_RESULT, FUNCTION_RESULT> FUNCTION_RESULT evaluateXPath(Document document, QName returnType, Function<QUERY_RESULT, FUNCTION_RESULT> converter) {
        try {
            javax.xml.xpath.XPath xpath = xpathFactory.newXPath();
            xpath.setNamespaceContext(new IgnoreNamespaceResolver(document));
            xpath.setXPathVariableResolver(QueryBindings.xpath(node.bindings(), context().variables()));
            // compiled for each evaluation: a compiled expression is not safe for threads, and the prefixes resolve
            // with the document; the text was checked when the specification was compiled
            @SuppressWarnings("unchecked") // the result is of the requested return type
            QUERY_RESULT result = (QUERY_RESULT) xpath.compile(node.expression()).evaluate(document, returnType);

            if (result == null) {
                // the document is content: it never goes into a message, which reaches logs and the health output
                throw new IllegalArgumentException(String.format("XPath expression %s returned null", node.expression()));
            }

            return converter.apply(result);

        } catch (IllegalArgumentException e) {
            throw e;
        } catch (XPathExpressionException e) {
            throw new IllegalArgumentException(String.format("XPath expression %s could not be evaluated", node.expression()), e);
        }
    }

    Document asDocument(Object data) {
        if (data instanceof Document document) {
            return document;

        } else if (data instanceof byte[]) {
            return (Document) parser.deserialize((byte[]) data);

        } else if (data instanceof String) {
            return (Document) parser.deserialize(((String) data).getBytes());

        } else {
            throw new IllegalArgumentException("Param value not supported: " + (data == null ? null : data.getClass().getName()));
        }
    }

    @Override
    public List<?> evaluateList(Object data) {
        Document document = asDocument(data);

        Function<NodeList, List<Document>> converter = (nodeList -> {
            List<Document> values = new ArrayList<>();
            for (int i = 0; i < nodeList.getLength(); i++) {
                values.add(convertNodeToDocument(nodeList.item(i)));
            }
            return values;
        });

        return evaluateXPath(document, NODESET, converter);
    }

    @Override
    public Object evaluateObject(Object data) {
        Document document = asDocument(data);
        return evaluateXPath(document, NODE, XPathHandler::convertNodeToDocument);
    }

    @Override
    public String evaluateStringLiteral(Object data) {
        Document document = asDocument(data);

        Function<Node, String> converter = (node -> {
            switch (node.getNodeType()) {
                case ELEMENT_NODE:
                    return node.getTextContent();

                case ATTRIBUTE_NODE, TEXT_NODE:
                    return node.getNodeValue();

                case CDATA_SECTION_NODE, ENTITY_REFERENCE_NODE, ENTITY_NODE, PROCESSING_INSTRUCTION_NODE, DOCUMENT_NODE,
                     DOCUMENT_TYPE_NODE, DOCUMENT_FRAGMENT_NODE, NOTATION_NODE:
                default:
                    throw new IllegalArgumentException("Node-type not supported!");
            }
        });

        return evaluateXPath(document, NODE, converter);
    }

    /**
     * A namespace context that resolves prefixes and namespace URIs with the declarations of a document.
     */
    public static class IgnoreNamespaceResolver implements NamespaceContext {
        private final Document document;

        /**
         * Creates a resolver of a document's declarations.
         *
         * @param document the document
         */
        public IgnoreNamespaceResolver(Document document) {
            this.document = document;
        }

        @Override
        public String getNamespaceURI(String prefix) {
            if (prefix.equals(XMLConstants.DEFAULT_NS_PREFIX)) {
                return document.lookupNamespaceURI(null);
            } else {
                return document.lookupNamespaceURI(prefix);
            }
        }

        @Override
        public String getPrefix(String namespaceURI) {
            return document.lookupPrefix(namespaceURI);
        }

        @Override
        public Iterator<String> getPrefixes(String namespaceURI) {
            return Collections.emptyIterator();
        }
    }
}
