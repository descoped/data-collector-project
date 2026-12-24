package io.descoped.dc.apidoc.odata;

import io.descoped.dc.api.draft.ApiDocumentException;

import javax.xml.XMLConstants;
import javax.xml.stream.Location;
import javax.xml.stream.XMLInputFactory;
import javax.xml.stream.XMLStreamConstants;
import javax.xml.stream.XMLStreamException;
import javax.xml.stream.XMLStreamReader;
import java.io.ByteArrayInputStream;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * An XML document as a tree of elements, read with the JDK's own StAX parser, hardened by itself: a DOCTYPE is refused
 * at once, so no DTD, no entity and nothing outside the document is ever read; an entity reference is then one that is
 * not declared, which the parser refuses. Elements nest at most {@value #MOST_DEPTH} deep. A failure names the line
 * and the column and says what is wrong in the reader's own words, never the parser's message, which may quote the
 * document.
 */
final class XmlTree {

    /** The deepest an element nests. */
    static final int MOST_DEPTH = 64;

    private XmlTree() {
    }

    /**
     * An element: its namespace and local name, its attributes by local name, its children and its text.
     *
     * @param namespace  the namespace URI, or "" for none
     * @param name       the local name
     * @param attributes the attributes, by their local names
     * @param children   the child elements
     * @param text       the text directly in it, trimmed
     * @param line       the line it starts on
     * @param column     the column it starts at
     */
    record Element(String namespace, String name, Map<String, String> attributes, List<Element> children,
                   String text, int line, int column) {

        String attribute(String local) {
            return attributes.get(local);
        }

        List<Element> children(String namespaceUri, String local) {
            List<Element> found = new ArrayList<>();
            for (Element child : children) {
                if (child.namespace.equals(namespaceUri) && child.name.equals(local)) {
                    found.add(child);
                }
            }
            return found;
        }

        String at() {
            return "line " + line + ", column " + column;
        }
    }

    /**
     * Reads a document.
     *
     * @param bytes the document
     * @return its root element
     * @throws ApiDocumentException if it is not well-formed, has a DOCTYPE, or nests too deep
     */
    static Element read(byte[] bytes) throws ApiDocumentException {
        XMLInputFactory factory = XMLInputFactory.newDefaultFactory();
        factory.setProperty(XMLInputFactory.SUPPORT_DTD, false);
        factory.setProperty(XMLInputFactory.IS_SUPPORTING_EXTERNAL_ENTITIES, false);
        factory.setProperty(XMLInputFactory.IS_REPLACING_ENTITY_REFERENCES, false);
        factory.setProperty(XMLConstants.ACCESS_EXTERNAL_DTD, "");
        factory.setProperty(XMLConstants.ACCESS_EXTERNAL_SCHEMA, "");
        factory.setProperty(XMLInputFactory.IS_COALESCING, true);
        try (Parsing parsing = new Parsing(factory.createXMLStreamReader(new ByteArrayInputStream(bytes)))) {
            return tree(parsing.reader());
        } catch (XMLStreamException e) {
            throw new ApiDocumentException(place(e.getLocation()) + "the document is not well-formed XML, or contains"
                    + " an entity that is not declared");
        } catch (RuntimeException e) {
            // the parser's own failures: its class alone, never its message
            throw new ApiDocumentException("the document cannot be read as XML (" + e.getClass().getName() + ")");
        }
    }

    // the parser, closed after the tree is read: XMLStreamReader is not AutoCloseable; a factory that gives no parser
    // fails here, before anything reads one
    private record Parsing(XMLStreamReader reader) implements AutoCloseable {

        Parsing {
            Objects.requireNonNull(reader, "the factory returned no parser");
        }

        @Override
        public void close() {
            try {
                reader.close();
            } catch (XMLStreamException _) {
                // nothing is left to read
            }
        }
    }

    private static Element tree(XMLStreamReader reader) throws XMLStreamException, ApiDocumentException {
        Deque<Building> open = new ArrayDeque<>();
        List<Element> roots = new ArrayList<>(1);
        while (reader.hasNext()) {
            switch (reader.next()) {
                case XMLStreamConstants.DTD -> throw new ApiDocumentException(place(reader.getLocation())
                        + "a DOCTYPE is refused: an OData document has none, and a DTD could refer to content outside"
                        + " the document");
                case XMLStreamConstants.ENTITY_REFERENCE -> throw new ApiDocumentException(place(reader.getLocation())
                        + "an entity reference is refused");
                case XMLStreamConstants.START_ELEMENT -> open.push(started(reader, open.size()));
                case XMLStreamConstants.CHARACTERS, XMLStreamConstants.CDATA -> text(open.peek(), reader.getText());
                case XMLStreamConstants.END_ELEMENT -> ended(open, roots);
                default -> {
                    // comments, processing instructions, white space outside the root
                }
            }
        }
        if (roots.isEmpty()) {
            throw new ApiDocumentException("the document has no element");
        }
        return roots.getFirst();
    }

    // an element that starts at the depth of those open
    private static Building started(XMLStreamReader reader, int depth) throws ApiDocumentException {
        if (depth == MOST_DEPTH) {
            throw new ApiDocumentException(place(reader.getLocation()) + "elements nest deeper than " + MOST_DEPTH);
        }
        Map<String, String> attributes = new LinkedHashMap<>();
        for (int i = 0; i < reader.getAttributeCount(); i++) {
            attributes.put(reader.getAttributeLocalName(i), reader.getAttributeValue(i));
        }
        Location location = reader.getLocation();
        String namespace = reader.getNamespaceURI();
        return new Building(namespace == null ? "" : namespace, reader.getLocalName(), attributes,
                location.getLineNumber(), location.getColumnNumber());
    }

    // text in the element open, or none outside the root
    private static void text(Building open, String text) {
        if (open != null) {
            open.text.append(text);
        }
    }

    // the element open ends: a child of the one around it, or the root
    private static void ended(Deque<Building> open, List<Element> roots) {
        Element element = open.pop().build();
        Building parent = open.peek();
        if (parent == null) {
            roots.add(element);
        } else {
            parent.children.add(element);
        }
    }

    // an element whose end is not read yet
    private static final class Building {
        private final String namespace;
        private final String name;
        private final Map<String, String> attributes;
        private final int line;
        private final int column;
        private final List<Element> children = new ArrayList<>();
        private final StringBuilder text = new StringBuilder();

        Building(String namespace, String name, Map<String, String> attributes, int line, int column) {
            this.namespace = namespace;
            this.name = name;
            this.attributes = attributes;
            this.line = line;
            this.column = column;
        }

        Element build() {
            return new Element(namespace, name, Collections.unmodifiableMap(attributes),
                    List.copyOf(children), text.toString().strip(), line, column);
        }
    }

    private static String place(Location location) {
        return location == null ? "" : "line " + location.getLineNumber() + ", column " + location.getColumnNumber()
                + ": ";
    }
}
