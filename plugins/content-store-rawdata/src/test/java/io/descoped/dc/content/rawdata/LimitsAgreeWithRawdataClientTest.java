package io.descoped.dc.content.rawdata;

import io.descoped.dc.api.content.ContentStoreLimits;
import io.descoped.rawdata.api.RawdataMessage;
import io.descoped.rawdata.api.spi.RawdataLimits;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

// the discarding store counts what it drops without a message to count, so dc keeps a counter of its own
// (ContentStoreLimits.size); it must stay what the client counts (RawdataLimits.size)
class LimitsAgreeWithRawdataClientTest {

    @Test
    void thatAMessageCountsTheSame() {
        for (RawdataMessage message : List.of(
                RawdataMessage.builder().position("1").put("entry", new byte[200]).put("manifest.json", new byte[285]).build(),
                RawdataMessage.builder().position("blåbær-€-😀").put("ø", new byte[0]).build(),
                RawdataMessage.builder().position("").put("a", new byte[1]).build())) {
            Map<String, Integer> lengths = new LinkedHashMap<>();
            for (String key : message.keys()) {
                lengths.put(key, message.length(key));
            }
            assertEquals(RawdataLimits.size(message), ContentStoreLimits.size(message.position(), lengths), message.position());
        }
    }
}
