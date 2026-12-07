package io.descoped.dc.core.document;

import org.junit.jupiter.api.Test;
import org.w3c.dom.Document;

import javax.xml.xpath.XPathExpressionException;
import javax.xml.xpath.XPathFactory;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class XmlTokenTest {

    static final String XML = "<feed><entry><id>1</id></entry><entry><id>2</id></entry></feed>";

    // the text an XPath query finds in an entry, which is a document of its own
    static String xpath(String query, Object entry) throws XPathExpressionException {
        return XPathFactory.newInstance().newXPath().evaluate(query, (Document) entry);
    }

    @Test
    void xmlTokenParser() throws XPathExpressionException {
        DocumentParserFeature parser = new XmlTokenParser();
        List<Object> entries = new ArrayList<>();
        parser.tokenDeserializer(new ByteArrayInputStream(XML.getBytes()), entries::add);
        // each child element of the root is an entry, read as a document of its own
        assertEquals(2, entries.size());
        assertEquals("1", xpath("/entry/id", entries.get(0)));
        assertEquals("2", xpath("/entry/id", entries.get(1)));
    }

    @Test
    void thatNamespacesAttributesAndTextAreKept() throws XPathExpressionException {
        String xml = """
                <?xml version='1.0' encoding='UTF-8'?>
                <hendelser xmlns="urn:no:example">
                  <hendelse type="a"><sekvensnummer>41</sekvensnummer><tekst><![CDATA[x < y]]></tekst></hendelse>
                  <hendelse type="b"><sekvensnummer>42</sekvensnummer></hendelse>
                </hendelser>""";
        DocumentParserFeature parser = new XmlTokenParser();
        List<Object> entries = new ArrayList<>();
        parser.tokenDeserializer(new ByteArrayInputStream(xml.getBytes(StandardCharsets.UTF_8)), entries::add);
        assertEquals(2, entries.size());
        assertEquals("41", xpath("/hendelse/sekvensnummer", entries.get(0)));
        assertEquals("b", xpath("/hendelse/@type", entries.get(1)));
        assertEquals("x < y", xpath("/hendelse/tekst", entries.get(0)));
        String serialized = new String(parser.serialize(entries.get(1)), StandardCharsets.UTF_8);
        // the entry carries the root's namespace declaration
        assertTrue(serialized.contains("<hendelse xmlns=\"urn:no:example\" type=\"b\"><sekvensnummer>42</sekvensnummer></hendelse>"), serialized);
    }

    // namespace-unaware, as deserialize(): a prefixed element or attribute keeps its prefix in its name, and the entry
    // carries the root's namespace declarations
    @Test
    void thatPrefixedNamesAreKeptAsDeserializeKeepsThem() {
        String xml = "<a:hendelser xmlns:a=\"urn:a\"><a:hendelse a:type=\"x\"><a:id>1</a:id></a:hendelse></a:hendelser>";
        String element = "<a:hendelse a:type=\"x\" xmlns:a=\"urn:a\"><a:id>1</a:id></a:hendelse>";
        DocumentParserFeature parser = new XmlTokenParser();
        List<Object> entries = new ArrayList<>();
        parser.tokenDeserializer(new ByteArrayInputStream(xml.getBytes(StandardCharsets.UTF_8)), entries::add);
        assertEquals(1, entries.size());
        Object alone = parser.deserialize(element.getBytes(StandardCharsets.UTF_8));
        assertEquals(new String(parser.serialize(alone), StandardCharsets.UTF_8),
                new String(parser.serialize(entries.get(0)), StandardCharsets.UTF_8));
    }

    @Test
    void thatAnEntrysOwnDeclarationsAndAttributePrefixesAreKept() {
        String element = "<hendelse xmlns:b=\"urn:b\" b:type=\"x\" xml:lang=\"nb\"><b:id>1</b:id></hendelse>";
        DocumentParserFeature parser = new XmlTokenParser();
        List<Object> entries = new ArrayList<>();
        parser.tokenDeserializer(new ByteArrayInputStream(("<feed>" + element + "</feed>")
                .getBytes(StandardCharsets.UTF_8)), entries::add);
        assertEquals(1, entries.size());
        Object alone = parser.deserialize(element.getBytes(StandardCharsets.UTF_8));
        assertEquals(new String(parser.serialize(alone), StandardCharsets.UTF_8),
                new String(parser.serialize(entries.get(0)), StandardCharsets.UTF_8));
    }

    // a DOCTYPE fails, as deserialize() refuses it
    @Test
    void thatADoctypeFails() {
        String xml = "<!DOCTYPE feed [<!ENTITY x \"y\">]><feed><entry/></feed>";
        DocumentParserFeature parser = new XmlTokenParser();
        List<Object> entries = new ArrayList<>();
        byte[] source = xml.getBytes(StandardCharsets.UTF_8);
        ByteArrayInputStream stream = new ByteArrayInputStream(source);
        assertThrows(RuntimeException.class, () -> parser.tokenDeserializer(stream, entries::add));
        assertThrows(RuntimeException.class, () -> parser.deserialize(source));
        assertTrue(entries.isEmpty());
    }

    @Test
    void thatAnEmptyRootGivesNoEntries() {
        DocumentParserFeature parser = new XmlTokenParser();
        List<Object> entries = new ArrayList<>();
        parser.tokenDeserializer(new ByteArrayInputStream("<feed/>".getBytes(StandardCharsets.UTF_8)), entries::add);
        assertTrue(entries.isEmpty());
    }
}
