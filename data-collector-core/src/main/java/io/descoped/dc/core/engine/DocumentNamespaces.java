package io.descoped.dc.core.engine;

import org.w3c.dom.Document;

import javax.xml.XMLConstants;
import javax.xml.namespace.NamespaceContext;
import java.util.Collections;
import java.util.Iterator;

/**
 * The namespaces of an XPath query: its prefixes, and the default namespace, resolve with the declarations of the
 * document it reads.
 *
 * @param document the document
 */
record DocumentNamespaces(Document document) implements NamespaceContext {

    @Override
    public String getNamespaceURI(String prefix) {
        return document.lookupNamespaceURI(XMLConstants.DEFAULT_NS_PREFIX.equals(prefix) ? null : prefix);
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
