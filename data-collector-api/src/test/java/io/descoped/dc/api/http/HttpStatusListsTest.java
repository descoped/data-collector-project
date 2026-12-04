package io.descoped.dc.api.http;

import io.descoped.dc.api.node.HttpStatusValidation;
import io.descoped.dc.api.node.builder.HttpStatusValidationBuilder;
import org.junit.jupiter.api.Test;

import java.util.List;

import static io.descoped.dc.api.Builders.status;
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

    // A7: two codes are a list of two codes; a range has its own name
    @Test
    void thatTwoCodesAreAListAndARangeHasItsOwnName() {
        HttpStatusValidationBuilder list = status().success(204, 404);
        HttpStatusValidationBuilder range = status().successRange(204, 404);

        assertEquals(status().success(204).success(404).<HttpStatusValidation>build(), list.<HttpStatusValidation>build());
        HttpStatusValidationBuilder known = status();
        HttpStatus.range(204, 404).forEach(code -> known.success(code.code()));
        assertEquals(known.<HttpStatusValidation>build(), range.<HttpStatusValidation>build());
        assertTrue(HttpStatus.range(204, 404).size() > 2, "the range holds the known codes between");

        assertEquals(status().fail(400).fail(500).<HttpStatusValidation>build(), status().fail(400, 500).<HttpStatusValidation>build());
        assertEquals(List.of(500, 501, 502, 503, 504, 505), HttpStatus.range(500, 599).stream().map(HttpStatus::code).toList());
    }

    // A8: a code that is not known has no status, and asking does not throw
    @Test
    void thatACodeThatIsNotKnownHasNoStatus() {
        assertEquals(HttpStatus.valueOf(404), HttpStatus.find(404).orElseThrow());
        assertTrue(HttpStatus.find(429).isEmpty());
    }
}
