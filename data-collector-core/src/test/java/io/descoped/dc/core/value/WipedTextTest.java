package io.descoped.dc.core.value;

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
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

    // the bytes are made in an array of dc's own, which is wiped: Charset.encode would leave the buffer it outgrows
    // (a text longer in UTF-8 than its estimate) on the heap as it is
    @Test
    void thatTheArrayItsBytesAreMadeInIsWiped() {
        String written = "æøå".repeat(20) + " a secret of a source";
        List<byte[]> worked = new ArrayList<>();
        try (WipedText text = new WipedText()) {
            text.append(written);

            assertArrayEquals(written.getBytes(StandardCharsets.UTF_8), text.bytes(StandardCharsets.UTF_8,
                    worked::add));
        }
        assertFalse(worked.isEmpty());
        for (byte[] array : worked) {
            assertArrayEquals(new byte[array.length], array);
        }
    }

    @Test
    void thatItsToStringShowsNoText() {
        try (WipedText text = new WipedText()) {
            assertEquals("WipedText", text.append("secret").toString());
        }
    }
}
