package io.descoped.dc.core.engine;

import io.descoped.dc.core.security.Masking;
import io.descoped.dc.core.value.WipedText;
import org.junit.jupiter.api.Test;

import java.net.URLEncoder;
import java.nio.CharBuffer;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

/*
 * The form encoding dc does itself, so that a secret is never made a String: it writes what URLEncoder writes; and the
 * masking of a description, which makes no String of a value it masks.
 */
class FormEncodingTest {

    private static String encoded(CharSequence text) {
        try (WipedText to = new WipedText()) {
            FormEncoding.encode(text, to);
            return to.text();
        }
    }

    @Test
    void thatEveryCharacterIsWrittenAsUrlEncoderWritesIt() {
        for (int c = 0; c <= Character.MAX_VALUE; c++) {
            String text = "a" + (char) c + "b";
            assertEquals(URLEncoder.encode(text, StandardCharsets.UTF_8), encoded(text), "U+" + c);
        }
        for (String text : List.of("", "😀", "x􏿿", "\ude00\ud83d", "\ud800", "a b+c&d=e:f%g",
                "\ud800𐀀")) {
            assertEquals(URLEncoder.encode(text, StandardCharsets.UTF_8), encoded(CharBuffer.wrap(text)), text);
        }
    }

    // RFC 6749 2.3.1: the client id and the secret, each encoded, joined and in Base64
    @Test
    void thatTheBasicOfAClientSecretIsMadeAsRfc6749Says() {
        String secret = "s3cr3t:+&= æ";

        assertEquals("Basic " + Base64.getEncoder().encodeToString((URLEncoder.encode("client 1",
                        StandardCharsets.UTF_8) + ":" + URLEncoder.encode(secret, StandardCharsets.UTF_8))
                        .getBytes(StandardCharsets.UTF_8)),
                FormEncoding.basic("client 1", CharBuffer.wrap(secret.toCharArray())));
    }

    @Test
    void thatAFormTakesTheRefreshTokenFromItsOwnArray() {
        Map<String, String> form = new LinkedHashMap<>();
        form.put("grant_type", "refresh_token");
        form.put("refresh_token", null);
        form.put("resource#0", "https://a.test");
        form.put("resource#1", "b c");

        assertEquals("grant_type=refresh_token&refresh_token=t%2Bk&resource=https%3A%2F%2Fa.test&resource=b+c",
                new String(Logins.formBytes(form, CharBuffer.wrap("t+k".toCharArray())), StandardCharsets.US_ASCII));
    }

    // the longest first, each occurrence from the left, and a value shorter than four characters left
    @Test
    void thatEveryValueIsMaskedWithoutACopyOfIt() {
        String mask = Masking.MASK;

        assertEquals(mask + " and " + mask + mask + "a, abc, " + mask,
                Logins.masked("secret-long and secretsecreta, abc, secret", List.of("abc",
                        CharBuffer.wrap("secret".toCharArray()), "secret-long")));
        assertEquals("nothing here", Logins.masked("nothing here", List.of("secret", "a longer value than the text")));
    }
}
