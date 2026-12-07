package io.descoped.dc.api.content;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MetadataContentTest {

    static final ObjectMapper JSON = new ObjectMapper();

    // the metadata as the manifest of a store has it
    static JsonNode element(MetadataContent metadata) throws Exception {
        return JSON.readTree(MetadataContent.manifest(List.of(metadata))).get(0);
    }

    @Test
    void thatMetadataHttpInfoAndStateAreBuilt() throws Exception {
        Map<String, Object> state = new LinkedHashMap<>();
        state.put("text", "a");
        state.put("number", 1);
        state.put("flag", true);

        JsonNode element = element(new MetadataContent.Builder()
                .topic("topic")
                .position("1")
                .resourceType(MetadataContent.ResourceType.ENTRY)
                .statusCode(200)
                .requestHeaders(Map.of("Accept", List.of("a", "b")))
                .responseHeaders(Map.of("Content-Type", List.of("application/json")))
                .state(state)
                .build());

        assertEquals("topic", element.get("metadata").get("topic").textValue());
        assertEquals("1", element.get("metadata").get("position").textValue());
        assertEquals("entry", element.get("metadata").get("resource-type").textValue());
        assertEquals(200, element.get("http-info").get("statusCode").intValue());
        assertEquals("a,b", element.get("http-info").get("request-headers").get("Accept").textValue());
        assertEquals("application/json", element.get("http-info").get("response-headers").get("Content-Type").textValue());
        assertEquals("a", element.get("state").get("text").textValue());
        assertEquals(1, element.get("state").get("number").intValue());
        assertTrue(element.get("state").get("flag").booleanValue());
    }

    @Test
    void thatNoStateLeavesTheStateOut() throws Exception {
        JsonNode element = element(new MetadataContent.Builder().state(null).build());
        assertFalse(element.has("state"));
    }

    @Test
    void thatTheManifestIsAnArrayOfTheMetadataInOrder() throws Exception {
        JsonNode manifest = JSON.readTree(MetadataContent.manifest(List.of(
                new MetadataContent.Builder().position("1").build(),
                new MetadataContent.Builder().position("2").build())));
        assertTrue(manifest.isArray());
        assertEquals("1", manifest.get(0).get("metadata").get("position").textValue());
        assertEquals("2", manifest.get(1).get("metadata").get("position").textValue());
        assertEquals(new MetadataContent.Builder().position("1").build().toJSON(), manifest.get(0).toString());
    }

    @Test
    void thatAnUnsupportedStateTypeIsRefused() {
        MetadataContent.Builder builder = new MetadataContent.Builder();
        Map<String, Object> state = Map.of("decimal", 1.5d);
        assertThrows(IllegalStateException.class, () -> builder.state(state));
    }
}
