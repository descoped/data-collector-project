package io.descoped.dc.core.document;

import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class QueryErrorMaskingTest {

    static final String TOKEN = "eyJhbGciOiJSUzI1NiJ9.secret-token-value";
    static final byte[] BROKEN = ("<root><token>" + TOKEN + "</token>").getBytes(StandardCharsets.UTF_8);
    // a bare word, which Jackson shows as the token it did not expect
    static final byte[] BARE = ("abc" + TOKEN.replace(".", "")).getBytes(StandardCharsets.UTF_8);

    @Test
    void thatAFailedXPathParseGivesTheDocumentBySizeOnly() {
        thatAFailedParseGivesTheDocumentBySizeOnly(new XPathParser());
    }

    @Test
    void thatAFailedXmlTokenParseGivesTheDocumentBySizeOnly() {
        thatAFailedParseGivesTheDocumentBySizeOnly(new XmlTokenParser());
    }

    @Test
    void thatAFailedJsonTokenParseGivesTheDocumentBySizeOnly() {
        JsonTokenParser parser = new JsonTokenParser();
        RuntimeException e = assertThrows(RuntimeException.class, () -> parser.deserialize(BARE));
        assertFalse(String.valueOf(e.getMessage()).contains(TOKEN.substring(0, 20)), e.getMessage());
        assertTrue(String.valueOf(e.getMessage()).contains(String.valueOf(BARE.length)), e.getMessage());
        assertNull(e.getCause(), "Jackson's failure, whose message shows the token, is not the cause");
    }

    @Test
    void thatAFailedXmlTokenStreamShowsNoNameOfTheDocument() {
        // an end tag that does not match: the parser's message names the element
        byte[] mismatched = "<root><secretname>1</other></root>".getBytes(StandardCharsets.UTF_8);
        XmlTokenParser parser = new XmlTokenParser();
        ByteArrayInputStream document = new ByteArrayInputStream(mismatched);
        RuntimeException e = assertThrows(RuntimeException.class, () -> parser.tokenDeserializer(document, _ -> { }));
        assertFalse(String.valueOf(e.getMessage()).contains("secretname"), e.getMessage());
        assertNull(e.getCause(), "the parser's failure, whose message may show a name of the document, is not the cause");
    }

    @Test
    void thatABrokenXmlDocumentPrintsNoNameOfItToStderr() {
        byte[] mismatched = "<root><secretname>1</other></root>".getBytes(StandardCharsets.UTF_8);
        PrintStream stderr = System.err;
        ByteArrayOutputStream printed = new ByteArrayOutputStream();
        System.setErr(new PrintStream(printed, true, StandardCharsets.UTF_8));
        try {
            XPathParser parser = new XPathParser();
            assertThrows(RuntimeException.class, () -> parser.deserialize(mismatched));
        } finally {
            System.setErr(stderr);
        }
        assertFalse(printed.toString(StandardCharsets.UTF_8).contains("secretname"), "stderr names the element");
    }

    private static void thatAFailedParseGivesTheDocumentBySizeOnly(DocumentParserFeature parser) {
        RuntimeException e = assertThrows(RuntimeException.class, () -> parser.deserialize(BROKEN));
        assertFalse(String.valueOf(e.getMessage()).contains(TOKEN), e.getMessage());
        assertTrue(String.valueOf(e.getMessage()).contains(String.valueOf(BROKEN.length)), e.getMessage());
        assertNull(e.getCause(), "the parser's failure, whose message may show a text of the document, is not the cause");
    }
}
