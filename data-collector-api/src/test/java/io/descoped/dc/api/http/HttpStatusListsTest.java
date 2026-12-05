package io.descoped.dc.api.http;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class HttpStatusListsTest {

    @Test
    void thatTheCodeListsCanBeRead() {
        assertTrue(HttpStatus.okCodes().contains(HttpStatus.valueOf(200)));
        assertTrue(HttpStatus.redirectionCodes().contains(HttpStatus.valueOf(301)));
        assertTrue(HttpStatus.clientErrorList().contains(HttpStatus.valueOf(404)));
        assertTrue(List.of(HttpStatus.clientErrorCodes()).contains(404));
        assertTrue(HttpStatus.serverErrorCodes().contains(HttpStatus.valueOf(500)));
        assertEquals(HttpStatus.okCodes(), HttpStatus.okCodes());
    }

    // A7: a range holds the known codes between its two ends, both ends included
    @Test
    void thatARangeHoldsTheKnownCodesBetween() {
        assertTrue(HttpStatus.range(204, 404).size() > 2, "the range holds the known codes between");
        assertEquals(List.of(500, 501, 502, 503, 504, 505), HttpStatus.range(500, 599).stream().map(HttpStatus::code).toList());
    }

    // A8: a code that is not known has no status, and asking does not throw
    @Test
    void thatACodeThatIsNotKnownHasNoStatus() {
        assertEquals(HttpStatus.valueOf(404), HttpStatus.find(404).orElseThrow());
        assertTrue(HttpStatus.find(429).isEmpty());
    }
}
