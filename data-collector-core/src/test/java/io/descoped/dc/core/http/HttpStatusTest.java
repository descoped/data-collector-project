package io.descoped.dc.core.http;

import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class HttpStatusTest {

    // a code with a name has its reason phrase, 429 and 503 among them, and each code is named once
    @Test
    void thatEachNamedCodeHasItsReasonPhrase() {
        assertEquals("Too Many Requests", HttpStatus.find(429).orElseThrow().reason());
        assertEquals("Service Unavailable", HttpStatus.find(503).orElseThrow().reason());
        assertEquals(HttpStatus.HTTP_NOT_FOUND, HttpStatus.valueOf(404));
        Set<Integer> codes = new HashSet<>();
        for (HttpStatus status : HttpStatus.values()) {
            assertTrue(status.code() >= 100 && status.code() <= 599, status::toString);
            assertTrue(codes.add(status.code()), () -> "named twice: " + status.code());
        }
    }

    // A8: a code without a name has no status, and asking does not throw
    @Test
    void thatACodeWithoutANameHasNoStatus() {
        assertTrue(HttpStatus.find(499).isEmpty());
        assertTrue(HttpStatus.find(299).isEmpty());
    }
}
