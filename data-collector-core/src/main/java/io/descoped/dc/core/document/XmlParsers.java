package io.descoped.dc.core.document;

import io.descoped.dc.api.query.QueryException;

import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.parsers.ParserConfigurationException;
import javax.xml.stream.XMLInputFactory;
import org.xml.sax.helpers.DefaultHandler;

import java.util.List;

/**
 * The XML parsers of dc: the JDK's own, whatever other parser the class path holds, set up the same way for every XML
 * dc reads.
 * <p>
 * A document with a DOCTYPE is refused, so no entity is declared, none grows and nothing outside the document is read.
 * That leaves XML's five entities and character references, each shorter than what writes it, so the size of a document
 * bounds them. The JDK all the same counts every one, such as the {@code &amp;} of a URL with a query, towards two
 * limits of 100,000 characters, which a large document passes: both are off.
 */
public final class XmlParsers {

    private static final List<String> ENTITY_SIZE_LIMITS =
            List.of("jdk.xml.maxGeneralEntitySizeLimit", "jdk.xml.totalEntitySizeLimit");
    // a limit of 0 is none
    private static final String NO_LIMIT = "0";

    private XmlParsers() {
    }

    /**
     * A builder of XML documents that does not read namespaces.
     *
     * @return the builder
     * @throws QueryException when the parser cannot be set up
     */
    public static DocumentBuilder documentBuilder() {
        try {
            DocumentBuilderFactory factory = DocumentBuilderFactory.newDefaultInstance();
            factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
            factory.setFeature("http://xml.org/sax/features/external-general-entities", false);
            factory.setFeature("http://xml.org/sax/features/external-parameter-entities", false);
            factory.setExpandEntityReferences(false);
            factory.setNamespaceAware(false);
            ENTITY_SIZE_LIMITS.forEach(limit -> factory.setAttribute(limit, NO_LIMIT));
            DocumentBuilder builder = factory.newDocumentBuilder();
            // without a handler the parser prints a broken document's names to stderr, so into the server's log; this
            // one prints nothing and still throws on a fatal error
            builder.setErrorHandler(new DefaultHandler());
            return builder;
        } catch (ParserConfigurationException e) {
            throw new QueryException(e);
        }
    }

    /**
     * A factory of stream readers, which read namespaces unless the caller says otherwise.
     *
     * @return the factory
     */
    public static XMLInputFactory inputFactory() {
        XMLInputFactory factory = XMLInputFactory.newDefaultFactory();
        factory.setProperty("jdk.xml.dtd.support", "deny");
        factory.setProperty(XMLInputFactory.SUPPORT_DTD, false);
        factory.setProperty(XMLInputFactory.IS_SUPPORTING_EXTERNAL_ENTITIES, false);
        ENTITY_SIZE_LIMITS.forEach(limit -> factory.setProperty(limit, NO_LIMIT));
        return factory;
    }
}
