package io.descoped.dc.server.content;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TopicClaimsTest {

    @Test
    void thatATopicIsClaimedOnce() {
        TopicClaims claims = new TopicClaims();

        assertTrue(claims.claim(Set.of("a")));
        assertFalse(claims.claim(Set.of("a")));
        claims.release(Set.of("a"));
        assertTrue(claims.claim(Set.of("a")));
    }

    @Test
    void thatTopicsAreClaimedAllOrNone() {
        TopicClaims claims = new TopicClaims();
        assertTrue(claims.claim(Set.of("b")));

        assertFalse(claims.claim(List.of("a", "b")), "b is claimed");

        assertTrue(claims.claim(Set.of("a")), "so a was not claimed with it");
    }
}
