package io.descoped.dc.api.content;

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class ContentStoreLimitsTest {

    @Test
    void thatLimitsThatCannotHoldAPositionAreRefused() {
        assertThrows(IllegalArgumentException.class, () -> new ContentStoreLimits(0, 600));
        assertThrows(IllegalArgumentException.class, () -> new ContentStoreLimits(10, 9), "a write carries a position");
        assertEquals(10, new ContentStoreLimits(10, 10).maxPublishBytes());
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
        assertEquals("A position is at most 10 bytes in UTF-8: 11", tooLong.getMessage());
        assertThrows(IllegalArgumentException.class, () -> limits.requirePublishable("ååååå1", 50), "eleven bytes in six characters");
        IllegalArgumentException tooLarge = assertThrows(IllegalArgumentException.class, () -> limits.requirePublishable("1", 101));
        assertEquals("A position contains at most 100 bytes: 101", tooLarge.getMessage());
    }
}
