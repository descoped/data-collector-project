package io.descoped.dc.core.engine;

import io.descoped.dc.core.value.WipedText;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Base64;

/**
 * {@code application/x-www-form-urlencoded} of a text that may be a secret, as {@code URLEncoder} writes it in UTF-8,
 * but from characters that are never made a {@code String} ({@code URLEncoder} takes one) and into a text that is wiped
 * ({@link WipedText}); and the {@code Authorization: Basic} of a client secret, made the same way.
 */
final class FormEncoding {

    private static final String HEX = "0123456789ABCDEF";
    private static final byte[] BASIC = "Basic ".getBytes(StandardCharsets.US_ASCII);

    private FormEncoding() {
    }

    /**
     * Appends a text, encoded.
     *
     * @param text the text
     * @param to   the text it is appended to
     */
    static void encode(CharSequence text, WipedText to) {
        int i = 0;
        while (i < text.length()) {
            i += encodeAt(text, i, to);
        }
    }

    // appends the character at i, encoded, or the pair of surrogates that starts there; gives how many it took
    private static int encodeAt(CharSequence text, int i, WipedText to) {
        char c = text.charAt(i);
        if (c >= 'a' && c <= 'z' || c >= 'A' && c <= 'Z' || c >= '0' && c <= '9' || c == '.' || c == '-'
                || c == '*' || c == '_') {
            to.append(c);
        } else if (c == ' ') {
            to.append('+');
        } else if (c < 0x80) {
            octet(c, to);
        } else if (c < 0x800) {
            octet(0xC0 | c >> 6, to);
            octet(0x80 | c & 0x3F, to);
        } else if (!Character.isSurrogate(c)) {
            octet(0xE0 | c >> 12, to);
            octet(0x80 | c >> 6 & 0x3F, to);
            octet(0x80 | c & 0x3F, to);
        } else if (Character.isHighSurrogate(c) && i + 1 < text.length()
                && Character.isLowSurrogate(text.charAt(i + 1))) {
            int point = Character.toCodePoint(c, text.charAt(i + 1));
            octet(0xF0 | point >> 18, to);
            octet(0x80 | point >> 12 & 0x3F, to);
            octet(0x80 | point >> 6 & 0x3F, to);
            octet(0x80 | point & 0x3F, to);
            return 2;
        } else {
            // half a pair: UTF-8 has no octets for it, and its replacement is written
            octet('?', to);
        }
        return 1;
    }

    /**
     * The value of {@code Authorization} that proves a client with its secret (RFC 6749 2.3.1): the client id and the
     * secret, each encoded, joined by {@code :}, in Base64 after {@code Basic}. The arrays it is made in are wiped; the
     * header itself is a {@code String}, as {@code java.net.http} takes a header.
     *
     * @param clientId the client id
     * @param secret   the client secret
     * @return the header's value
     */
    static String basic(String clientId, CharSequence secret) {
        try (WipedText pair = new WipedText()) {
            encode(clientId, pair);
            pair.append(':');
            encode(secret, pair);
            byte[] raw = pair.bytes(StandardCharsets.US_ASCII);
            byte[] encoded = Base64.getEncoder().encode(raw);
            byte[] header = Arrays.copyOf(BASIC, BASIC.length + encoded.length);
            System.arraycopy(encoded, 0, header, BASIC.length, encoded.length);
            try {
                return new String(header, StandardCharsets.US_ASCII);
            } finally {
                Arrays.fill(raw, (byte) 0);
                Arrays.fill(encoded, (byte) 0);
                Arrays.fill(header, (byte) 0);
            }
        }
    }

    private static void octet(int octet, WipedText to) {
        to.append('%').append(HEX.charAt(octet >> 4)).append(HEX.charAt(octet & 0x0F));
    }
}
