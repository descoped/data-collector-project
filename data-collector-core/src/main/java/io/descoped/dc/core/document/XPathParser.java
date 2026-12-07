package io.descoped.dc.core.document;

import io.descoped.dc.api.query.QueryException;
import io.descoped.dc.core.security.Masking;
import org.w3c.dom.Document;
import org.w3c.dom.Node;
import org.xml.sax.SAXException;

import javax.xml.XMLConstants;
import javax.xml.transform.Transformer;
import javax.xml.transform.TransformerFactory;
import javax.xml.transform.dom.DOMSource;
import javax.xml.transform.stream.StreamResult;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.StringWriter;
import java.util.function.Consumer;

/**
 * The document parser of {@code XPath} queries: serializes and deserializes XML documents without DTDs or external
 * entities, namespace-unaware. It does not deserialize by tokens.
 */
public class XPathParser implements DocumentParserFeature {

    /**
     * Creates a parser.
     */
    public XPathParser() {
        // the parser keeps no state
    }

    @Override
    public byte[] serialize(Object document) {
        try (StringWriter writer = new StringWriter()) {
            TransformerFactory transformerFactory = TransformerFactory.newDefaultInstance();
            transformerFactory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);

            // Disable external DTDs and stylesheets
            transformerFactory.setAttribute(XMLConstants.ACCESS_EXTERNAL_DTD, "");
            transformerFactory.setAttribute(XMLConstants.ACCESS_EXTERNAL_STYLESHEET, "");

            Transformer transformer = transformerFactory.newTransformer();
            transformer.transform(new DOMSource((Node) document), new StreamResult(writer));
            return writer.toString().getBytes();
        } catch (RuntimeException e) {
            throw e;
        } catch (Exception e) {
            // the transformer's message may show a part of the item: its class alone, and not as the cause
            throw new QueryException("An XML item cannot be written: " + e.getClass().getSimpleName());
        }
    }

    @Override
    public Object deserialize(byte[] source) {
        try (ByteArrayInputStream bais = new ByteArrayInputStream(source)) {
            Document doc = XmlParsers.documentBuilder().parse(bais);
            doc.normalizeDocument();
            return doc;
        } catch (SAXException | IOException e) {
            // the parser's message may show a name or a text of the document: its failure is told by its class and
            // where it is, and is not the cause
            throw new QueryException("Error parsing " + Masking.body(source, (String) null) + ": "
                    + ParseFailure.of(e));
        }
    }

    @Override
    public void tokenDeserializer(InputStream source, Consumer<Object> entryCallback) {
        throw new UnsupportedOperationException();
    }
}
