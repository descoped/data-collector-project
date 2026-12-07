package io.descoped.dc.core;

import io.descoped.dc.core.document.DocumentParserFeature;
import io.descoped.dc.core.document.XPathParser;
import org.junit.jupiter.api.Test;
import org.w3c.dom.Document;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

class XPathTest {

    final String xml = "<?xml version=\"1.0\"?>" +
            "<feed>" +
            "    <id>" +
            "        http://folkeregisteret-api-konsument-playground.sits.no/folkeregisteret/offentlig-med-hjemmel/api/v1/hendelser/feed" +
            "    </id>" +
            "    <title>Offentlig hendelsesliste</title>" +
            "    <author>" +
            "        <name>Skatteetaten</name>" +
            "    </author>" +
            "    <link rel='self' type='application/atom+xml'" +
            "          href='http://folkeregisteret-api-konsument-playground.sits.no/folkeregisteret/offentlig-med-hjemmel/api/v1/hendelser/feed?seq=1'/>" +
            "    <link rel='first' type='application/atom+xml'" +
            "          href='http://folkeregisteret-api-konsument-playground.sits.no/folkeregisteret/offentlig-med-hjemmel/api/v1/hendelser/feed?seq=0'/>" +
            "    <link rel='next' type='application/atom+xml'" +
            "          href='http://folkeregisteret-api-konsument-playground.sits.no/folkeregisteret/offentlig-med-hjemmel/api/v1/hendelser/feed?seq=1001'/>" +
            "    <updated>2019-09-20T16:26:48.597Z</updated>" +
            "    <entry>" +
            "        <id>1</id>" +
            "    </entry>" +
            "    <entry>" +
            "        <id>2</id>" +
            "    </entry>" +
            "    <entry>" +
            "        <id>3</id>" +
            "    </entry>" +
            "</feed>";

    // a document read and written again reads back the same; what an XPath query and a regular expression give of it
    // is in TextQueryPinsTest and the golden runs
    @Test
    void testXpathParser() {
        DocumentParserFeature parser = new XPathParser();
        Document document = (Document) parser.deserialize(xml.getBytes());
        assertNotNull(document);
        byte[] serialized = parser.serialize(document);
        assertArrayEquals(parser.serialize(parser.deserialize(serialized)), parser.serialize(document));
    }
}
