package io.descoped.dc.core.el;

import org.junit.jupiter.api.Test;

import java.math.BigDecimal;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

class ELCastTest {

    private final ELCast cast = new ELCast();

    @Test
    void thatValuesAreCast() {
        assertEquals(1.5f, cast.toFloat("1.5"));
        assertEquals(1.5d, cast.toDouble("1.5"));
        assertEquals(42, cast.toInteger("42"));
        assertEquals(42L, cast.toLong("42"));
    }

    // a number is cast by its text, as a template writes it: a whole number, also 5.0, is cast to every type
    @Test
    void thatANumberIsCastByItsText() {
        assertEquals(42L, cast.toLong(42L));
        assertEquals(42L, cast.toLong(42));
        assertEquals(5L, cast.toLong(5.0));
        assertEquals(5L, cast.toLong(new BigDecimal("5")));
        assertEquals(42, cast.toInteger(42L));
        assertEquals(1.5d, cast.toDouble(new BigDecimal("1.5")));
        assertEquals(2.5f, cast.toFloat(2.5));
        assertEquals("The text is not a number of the type Long",
                assertThrows(NumberFormatException.class, () -> cast.toLong(new BigDecimal("1.5"))).getMessage());
        assertEquals("The text is not a number of the type Long",
                assertThrows(NumberFormatException.class, () -> cast.toLong(true)).getMessage());
    }

    @Test
    void thatNullIsNull() {
        assertNull(cast.toFloat(null));
        assertNull(cast.toDouble(null));
        assertNull(cast.toInteger(null));
        assertNull(cast.toLong(null));
    }

    // the text may be a secret, so the message says what it is not and holds no part of it
    @Test
    void thatATextThatIsNotANumberIsANumberFormatExceptionWithoutTheText() {
        assertEquals("The text is not a number of the type Float",
                assertThrows(NumberFormatException.class, () -> cast.toFloat("s3cr3t")).getMessage());
        assertEquals("The text is not a number of the type Double",
                assertThrows(NumberFormatException.class, () -> cast.toDouble("s3cr3t")).getMessage());
        assertEquals("The text is not a number of the type Integer",
                assertThrows(NumberFormatException.class, () -> cast.toInteger("s3cr3t")).getMessage());
        assertEquals("The text is not a number of the type Long",
                assertThrows(NumberFormatException.class, () -> cast.toLong("s3cr3t")).getMessage());
    }
}
