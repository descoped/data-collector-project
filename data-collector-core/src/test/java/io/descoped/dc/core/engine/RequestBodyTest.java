package io.descoped.dc.core.engine;

import org.junit.jupiter.api.Test;

import java.net.http.HttpRequest;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.Flow;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

/*
 * A request body as a value: it never shows its bytes, which can hold a signed grant, and two bodies with the same
 * publisher, content type and bytes are equal by content.
 */
class RequestBodyTest {

    static final String SECRET = "grant_type=jwt-bearer&assertion=synthetic.secret.grant";

    @Test
    void thatABodyNeverShowsItsBytes() {
        byte[] bytes = SECRET.getBytes(StandardCharsets.UTF_8);
        RequestBodies.Body body = new RequestBodies.Body(HttpRequest.BodyPublishers.ofByteArray(bytes),
                "application/x-www-form-urlencoded", bytes);
        assertFalse(body.toString().contains("synthetic.secret.grant"), body.toString());
    }

    @Test
    void thatTwoBodiesWithTheSameBytesAreEqual() {
        Flow.Publisher<ByteBuffer> publisher = HttpRequest.BodyPublishers.ofByteArray(new byte[0]);
        RequestBodies.Body one = new RequestBodies.Body(publisher, "text/plain", SECRET.getBytes(StandardCharsets.UTF_8));
        RequestBodies.Body other = new RequestBodies.Body(publisher, "text/plain", SECRET.getBytes(StandardCharsets.UTF_8));
        assertEquals(one, other);
        assertEquals(one.hashCode(), other.hashCode());
    }
}
