package io.descoped.dc.testkit.simulator;

import io.descoped.dc.testkit.simulator.ScriptedSource.Answer;
import io.descoped.dc.testkit.simulator.ScriptedSource.Received;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/*
 * One made-up document, written as XML or as JSON, and what a request asks for, read from its query and its Accept.
 */
class DocumentsTest {

    static Received request(String target, String accept) {
        Map<String, List<String>> headers = accept == null ? Map.of() : Map.of("Accept", List.of(accept));
        return new Received("GET", target, headers, new byte[0], Instant.now(), 0, 1);
    }

    @Test
    void aDocumentIsWrittenAsXmlOrAsJson() {
        Map<String, Object> entry = new LinkedHashMap<>();
        entry.put("id", "1");
        entry.put("title", "a < b & \"c\"");
        entry.put("none", null);
        Map<String, Object> feed = new LinkedHashMap<>();
        feed.put("entry", List.of(entry, Map.of("id", "2")));

        assertEquals("<?xml version=\"1.0\" encoding=\"UTF-8\"?><f:feed xmlns:f=\"urn:feed\"><f:entry><f:id>1</f:id>"
                + "<f:title>a &lt; b &amp; &quot;c&quot;</f:title></f:entry><f:entry><f:id>2</f:id></f:entry>"
                + "</f:feed>", Documents.toXml("feed", "urn:feed", "f", feed));
        assertEquals("{\"entry\":[{\"id\":\"1\",\"title\":\"a < b & \\\"c\\\"\",\"none\":null},{\"id\":\"2\"}]}",
                Documents.toJson(feed));
        Answer answer = Documents.answer(201, Documents.JSON, "{\"ü\": 1}");
        assertEquals(201, answer.status());
        assertEquals(Documents.JSON, answer.contentType());
        assertEquals("{\"ü\": 1}", new String(answer.body(), StandardCharsets.UTF_8));
    }

    @Test
    void whatARequestAsksForIsRead() {
        Received request = request("/feed?page=2&kind=a%20b&kind=c&flag", "application/atom+xml");
        Map<String, List<String>> query = Documents.query(request);
        assertEquals(List.of("a b", "c"), query.get("kind"));
        assertEquals(List.of(""), query.get("flag"));
        assertEquals(2L, Documents.number(Documents.first(query, "page")));
        assertNull(Documents.number(Documents.first(query, "kind")));
        assertNull(Documents.first(query, "none"));
        assertEquals(Map.of(), Documents.query(request("/feed", null)));

        assertTrue(Documents.wantsXml(request));
        assertTrue(Documents.acceptable(request));
        assertFalse(Documents.wantsXml(request("/", "application/json")));
        assertTrue(Documents.acceptable(request("/", null)));
        assertFalse(Documents.acceptable(request("/", "text/html")));
    }
}
