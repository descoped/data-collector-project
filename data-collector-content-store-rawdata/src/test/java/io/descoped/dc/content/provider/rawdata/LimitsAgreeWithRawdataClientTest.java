package io.descoped.dc.content.provider.rawdata;

import io.descoped.dc.api.content.ContentStoreLimits;
import io.descoped.dc.api.content.ContentTopics;
import io.descoped.rawdata.api.RawdataMessage;
import io.descoped.rawdata.api.RawdataTopics;
import io.descoped.rawdata.api.spi.RawdataLimits;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

// the content store's limits and topic names are dc's own, and they are rawdata-client's: when the client changes a
// key, a default, the way it counts a size or the names it takes, this fails and dc follows
class LimitsAgreeWithRawdataClientTest {

    @Test
    void thatTheKeysAndTheDefaultsAreTheClients() {
        assertEquals(RawdataLimits.MAX_POSITION_BYTES, ContentStoreLimits.MAX_POSITION_BYTES);
        assertEquals(RawdataLimits.MAX_PUBLISH_BYTES, ContentStoreLimits.MAX_PUBLISH_BYTES);
        assertEquals(RawdataLimits.DEFAULT_MAX_POSITION_BYTES, ContentStoreLimits.DEFAULT_MAX_POSITION_BYTES);
        assertEquals(RawdataLimits.DEFAULT_MAX_PUBLISH_BYTES, ContentStoreLimits.DEFAULT_MAX_PUBLISH_BYTES);
        assertEquals(RawdataLimits.MAX_PUBLISH_BYTES_CEILING, ContentStoreLimits.MAX_PUBLISH_BYTES_CEILING);
        assertEquals(RawdataLimits.MESSAGE_OVERHEAD_BYTES, ContentStoreLimits.MESSAGE_OVERHEAD_BYTES);
        assertEquals(RawdataLimits.CONTENT_OVERHEAD_BYTES, ContentStoreLimits.CONTENT_OVERHEAD_BYTES);
    }

    @Test
    void thatAConfigurationTheClientRefusesIsRefused() {
        for (Map<String, String> configuration : List.of(
                Map.of(RawdataLimits.MAX_POSITION_BYTES, "0"),
                Map.of(RawdataLimits.MAX_POSITION_BYTES, "ten"),
                Map.of(RawdataLimits.MAX_POSITION_BYTES, "10", RawdataLimits.MAX_PUBLISH_BYTES, "41"),
                Map.of(RawdataLimits.MAX_PUBLISH_BYTES, String.valueOf(RawdataLimits.MAX_PUBLISH_BYTES_CEILING + 1)))) {
            assertThrows(IllegalArgumentException.class, () -> RawdataLimits.of(configuration), configuration.toString());
            assertThrows(IllegalArgumentException.class, () -> ContentStoreLimits.of(configuration), configuration.toString());
        }
        Map<String, String> smallest = Map.of(RawdataLimits.MAX_POSITION_BYTES, "10", RawdataLimits.MAX_PUBLISH_BYTES, "42");
        assertEquals(RawdataLimits.of(smallest).maxPublishBytes(), ContentStoreLimits.of(smallest).maxPublishBytes());
    }

    @Test
    void thatAMessageCountsTheSame() {
        for (RawdataMessage message : List.of(
                RawdataMessage.builder().position("1").put("entry", new byte[200]).put("manifest.json", new byte[285]).build(),
                RawdataMessage.builder().position("blåbær-€-😀").put("ø", new byte[0]).build(),
                RawdataMessage.builder().position("").put("a", new byte[1]).build())) {
            assertEquals(RawdataLimits.size(message), RawdataClientContentStreamProducer.size(message), message.position());
        }
    }

    @Test
    void thatANameIsATopicForBothOrForNeither() {
        for (String name : List.of("a", "7", "Topic-1", "ske.freg_2026-pages", "x".repeat(100), "x".repeat(101), "", " ", "bad name",
                "-dash-first", ".dot-first", "_first", "a/b", "../up", "blåbær", "a\n")) {
            assertEquals(RawdataTopics.isValid(name), ContentTopics.isValid(name), "'" + name + "'");
        }
    }
}
