package io.descoped.dc.api.content;

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class ContentStoreLimitsTest {

    @Test
    void thatTheDefaultsAreReadWhenNothingIsConfigured() {
        assertEquals(2000, ContentStoreLimits.DEFAULT.maxPositionBytes());
        assertEquals(256 * 1024 * 1024, ContentStoreLimits.DEFAULT.maxPublishBytes());
        assertEquals(ContentStoreLimits.DEFAULT, ContentStoreLimits.of(Map.of()));
        assertEquals(new ContentStoreLimits(10, 600), ContentStoreLimits.of(Map.of(
                ContentStoreLimits.MAX_POSITION_BYTES, "10",
                ContentStoreLimits.MAX_PUBLISH_BYTES, "600")));
        assertEquals(new ContentStoreLimits(10, ContentStoreLimits.DEFAULT_MAX_PUBLISH_BYTES), ContentStoreLimits.of(Map.of(
                ContentStoreLimits.MAX_POSITION_BYTES, "10")));
    }

    @Test
    void thatLimitsThatCannotHoldAPositionAreRefused() {
        assertThrows(IllegalArgumentException.class, () -> new ContentStoreLimits(0, 600));
        assertThrows(IllegalArgumentException.class, () -> new ContentStoreLimits(10, 41), "the longest position and 32 bytes more is 42");
        assertEquals(42, new ContentStoreLimits(10, 42).maxPublishBytes());
        assertThrows(IllegalArgumentException.class, () -> new ContentStoreLimits(10, ContentStoreLimits.MAX_PUBLISH_BYTES_CEILING + 1));
        assertEquals(ContentStoreLimits.MAX_PUBLISH_BYTES_CEILING, new ContentStoreLimits(10, ContentStoreLimits.MAX_PUBLISH_BYTES_CEILING).maxPublishBytes());
    }

    @Test
    void thatAValueThatIsNotAWholeNumberIsRefusedByItsKey() {
        Map<String, String> configuration = Map.of(ContentStoreLimits.MAX_PUBLISH_BYTES, "1 MiB");
        IllegalArgumentException refused = assertThrows(IllegalArgumentException.class, () -> ContentStoreLimits.of(configuration));
        assertEquals("Configuration 'rawdata.limits.max-publish-bytes' must be a whole number: '1 MiB'", refused.getMessage());
        assertThrows(NullPointerException.class, () -> ContentStoreLimits.of(null));
    }

    // 32 for the position, its own bytes, and for each content 10, its key's bytes and its stored length
    @Test
    void thatASizeCountsThePositionTheKeysAndTheStoredLengths() {
        Map<String, Integer> storedLengths = new LinkedHashMap<>();
        assertEquals(32 + 1, ContentStoreLimits.size("1", storedLengths));
        storedLengths.put("entry", 200);
        storedLengths.put("manifest.json", 285);
        assertEquals(32 + 1 + (10 + 5 + 200) + (10 + 13 + 285), ContentStoreLimits.size("1", storedLengths));
        assertEquals(32 + 2 + (10 + 2 + 0), ContentStoreLimits.size("å", Map.of("ø", 0)), "names count in UTF-8");
        assertEquals(32, ContentStoreLimits.size(null, Map.of()));
    }

    @Test
    void thatALengthInUtf8IsWhatGetBytesGives() {
        for (String text : List.of("", "abc", "blåbærsyltetøy", "€", "😀", "a\uD83Db", "\uDE00", "x".repeat(3000) + "å")) {
            assertEquals(text.getBytes(StandardCharsets.UTF_8).length, ContentStoreLimits.utf8Length(text), text);
        }
        assertEquals(0, ContentStoreLimits.utf8Length(null));
    }

    // sizes against a limit of 100: a write is filled until the next one does not fit; one that fits no write is alone
    @Test
    void thatAPublishIsSplitIntoWritesInOrder() {
        ContentStoreLimits limits = new ContentStoreLimits(10, 100);
        assertEquals(List.of(), limits.calls(List.<Long>of(), Long::longValue));
        assertEquals(List.of(List.of(40L, 60L)), limits.calls(List.of(40L, 60L), Long::longValue), "exactly the limit is one write");
        assertEquals(List.of(List.of(40L), List.of(61L)), limits.calls(List.of(40L, 61L), Long::longValue));
        assertEquals(List.of(List.of(30L, 30L, 30L), List.of(30L, 30L)), limits.calls(List.of(30L, 30L, 30L, 30L, 30L), Long::longValue));
        assertEquals(List.of(List.of(10L), List.of(500L), List.of(10L, 10L)), limits.calls(List.of(10L, 500L, 10L, 10L), Long::longValue));
        assertEquals(List.of(List.of(500L)), limits.calls(List.of(500L), Long::longValue));
    }

    @Test
    void thatAPositionIsCheckedForItsLengthAndItsSize() {
        ContentStoreLimits limits = new ContentStoreLimits(10, 100);
        limits.requirePublishable("1234567890", 100);
        limits.requirePublishable("", 32);
        IllegalArgumentException tooLong = assertThrows(IllegalArgumentException.class, () -> limits.requirePublishable("12345678901", 50));
        assertEquals("A position is at most 10 bytes in UTF-8 ('rawdata.limits.max-position-bytes'): 11", tooLong.getMessage());
        assertThrows(IllegalArgumentException.class, () -> limits.requirePublishable("ååååå1", 50), "eleven bytes in six characters");
        IllegalArgumentException tooLarge = assertThrows(IllegalArgumentException.class, () -> limits.requirePublishable("1", 101));
        assertEquals("A position carries at most 100 bytes ('rawdata.limits.max-publish-bytes'): 101", tooLarge.getMessage());
    }
}
