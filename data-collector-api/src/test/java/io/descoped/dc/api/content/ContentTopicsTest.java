package io.descoped.dc.api.content;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ContentTopicsTest {

    @Test
    void thatATopicNameIsLettersDigitsAndThreeMarks() {
        for (String topic : List.of("a", "7", "topic", "Topic-1", "ske.freg_2026-pages", "x".repeat(100))) {
            assertTrue(ContentTopics.isValid(topic), topic);
            assertEquals(topic, ContentTopics.requireValid(topic));
        }
    }

    @Test
    void thatAnotherNameIsRefused() {
        for (String name : List.of("", " ", "bad name", "-dash-first", ".dot-first", "_first", "a/b", "../up", "a\\b", "blåbær", "a;drop", "a\n", "x".repeat(101))) {
            assertFalse(ContentTopics.isValid(name), name);
            assertThrows(IllegalArgumentException.class, () -> ContentTopics.requireValid(name), name);
        }
        assertFalse(ContentTopics.isValid(null));
        assertThrows(NullPointerException.class, () -> ContentTopics.requireValid(null));
    }

    // a name is input: the message shows only the start of it (how much is rawdata-client's rule)
    @Test
    void thatTheMessageShowsOnlyTheStartOfALongName() {
        String name = "x".repeat(5000);
        IllegalArgumentException refused = assertThrows(IllegalArgumentException.class, () -> ContentTopics.requireValid(name));
        assertTrue(refused.getMessage().length() < 250, refused.getMessage());
        assertTrue(refused.getMessage().contains("'" + "x".repeat(100)), refused.getMessage());
        assertFalse(refused.getMessage().contains("x".repeat(1000)), refused.getMessage());
    }
}
