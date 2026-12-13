package io.descoped.dc.content.discarding.tests;

import io.descoped.dc.api.content.ContentStore;
import io.descoped.dc.api.content.ContentStoreProvider;
import io.descoped.dc.api.fetch.FetchInfo;
import io.descoped.rawdata.api.RawdataMessage;
import io.descoped.rawdata.api.spi.RawdataLimits;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

// the discarding store behaves as the rawdata store does, in the words of a refusal too: those of the rawdata client,
// which name the keys that set the limits. Each refusal is held to what the client says of a message of its own
class RefusesAsRawdataTest {

    private static final Map<String, String> CONFIGURATION = Map.of(
            RawdataLimits.MAX_POSITION_BYTES, "10",
            RawdataLimits.MAX_PUBLISH_BYTES, "600");

    private static FetchInfo request() {
        return FetchInfo.http(List.of(), "http://localhost/refusal", 200, Map.of(), Map.of(), 1);
    }

    private static String clientsWords(RawdataMessage message) {
        return assertThrows(IllegalArgumentException.class, () -> RawdataLimits.of(CONFIGURATION).requirePublishable(message))
                .getMessage();
    }

    @Test
    void thatAPositionTooLongIsRefusedInTheClientsWords() {
        String position = "12345678901";
        try (ContentStore store = ContentStoreProvider.open("discarding", CONFIGURATION)) {
            store.bufferDocument("refusal", position, "entry", "x".getBytes(StandardCharsets.UTF_8), request());
            String words = assertThrows(IllegalArgumentException.class, () -> store.publish("refusal", position)).getMessage();

            assertEquals(clientsWords(RawdataMessage.builder().position(position).put("entry", new byte[1]).build()), words);
        }
    }

    @Test
    void thatAWriteTooLargeIsRefusedInTheClientsWords() {
        byte[] large = new byte[600];
        try (ContentStore store = ContentStoreProvider.open("discarding", CONFIGURATION)) {
            store.bufferDocument("refusal", "1", "entry", large, request());
            String words = assertThrows(IllegalArgumentException.class, () -> store.publish("refusal", "1")).getMessage();

            assertEquals(clientsWords(RawdataMessage.builder().position("1").put("entry", large).build()), words);
        }
    }
}
