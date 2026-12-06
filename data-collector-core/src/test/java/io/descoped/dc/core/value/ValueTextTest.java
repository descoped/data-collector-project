package io.descoped.dc.core.value;

import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

// a value written into a text: a number in decimal, a whole number without a fraction, a boolean as true or false
class ValueTextTest {

    @Test
    void thatATextIsItself() {
        assertEquals("5", ValueText.of("5"));
        assertEquals("5.0", ValueText.of("5.0"));
        assertNull(ValueText.of(null));
    }

    @Test
    void thatAWholeNumberHasNoFraction() {
        assertEquals("5", ValueText.of(5L));
        assertEquals("-1", ValueText.of(-1));
        assertEquals("5", ValueText.of(5.0));
        assertEquals("5", ValueText.of(5.0f));
        assertEquals("1000", ValueText.of(new BigDecimal("1E+3")));
        assertEquals("0", ValueText.of(new BigDecimal("0.00")));
        assertEquals("92233720368547758070", ValueText.of(new BigInteger("92233720368547758070")));
        assertEquals("100000000000000000000", ValueText.of(1e20));
    }

    @Test
    void thatADecimalIsWrittenWithoutAnExponent() {
        assertEquals("1.5", ValueText.of(1.5));
        assertEquals("1.5", ValueText.of(new BigDecimal("1.50")));
        assertEquals("0.0000001", ValueText.of(1e-7));
        assertEquals("NaN", ValueText.of(Double.NaN));
        assertEquals("Infinity", ValueText.of(Double.POSITIVE_INFINITY));
    }

    @Test
    void thatABooleanIsTrueOrFalse() {
        assertEquals("true", ValueText.of(true));
        assertEquals("false", ValueText.of(false));
    }

    @Test
    void thatAnyOtherValueIsItsText() {
        assertEquals("[1, 2]", ValueText.of(List.of(1, 2)));
    }
}
