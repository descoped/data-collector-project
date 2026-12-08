package io.descoped.dc.core.value;

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;

class WipedTextTest {

    @Test
    void thatAnOutgrownArrayAndTheLastOneAreWiped() {
        WipedText text = new WipedText(4);
        text.append("se").append('c').append("r".toCharArray());
        char[] first = text.array();
        assertEquals("secr", String.valueOf(first));

        text.append("et of a source");

        assertNotSame(first, text.array());
        assertArrayEquals(new char[first.length], first);
        assertEquals("secret of a source", text.text());
        CharSequence view = text.view();
        char[] last = text.array();
        text.close();
        assertArrayEquals(new char[last.length], last);
        assertEquals("\0".repeat("secret of a source".length()), view.toString());
        assertEquals("", text.text());
    }

    // as String.getBytes gives them, also for what is not UTF-8: half a pair is its replacement
    @Test
    void thatItsBytesAreThoseOfTheString() {
        String written = "pass æøå € 😀 \ud800 end";
        try (WipedText text = new WipedText()) {
            text.append(written);

            assertArrayEquals(written.getBytes(StandardCharsets.UTF_8), text.bytes(StandardCharsets.UTF_8));
            assertArrayEquals(written.getBytes(StandardCharsets.ISO_8859_1), text.bytes(StandardCharsets.ISO_8859_1));
        }
    }

    @Test
    void thatItsToStringShowsNoText() {
        try (WipedText text = new WipedText()) {
            assertEquals("WipedText", text.append("secret").toString());
        }
    }
}
