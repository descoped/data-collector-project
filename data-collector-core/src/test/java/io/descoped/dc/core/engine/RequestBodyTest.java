package io.descoped.dc.core.engine;

import org.junit.jupiter.api.Test;

import java.net.http.HttpRequest;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Flow;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/*
 * A request body as a value: it never shows its bytes, which can hold a signed grant, and two bodies with the same
 * publisher, content type and bytes are equal by content. The bytes of a body dc makes are published as they are, so
 * the array it wipes is the body's one copy: java.net.http's publisher of an array copies it for each subscriber.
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

    @Test
    void thatAFormIsPublishedWithNoCopy() {
        byte[] bytes = SECRET.getBytes(StandardCharsets.UTF_8);
        RequestBodies.Body body = RequestBodies.form(bytes);
        HttpRequest.BodyPublisher publisher = (HttpRequest.BodyPublisher) body.publisher();
        assertEquals(bytes.length, publisher.contentLength());
        for (int subscriber = 0; subscriber < 2; subscriber++) {
            List<ByteBuffer> buffers = published(publisher);
            assertEquals(1, buffers.size());
            assertSame(bytes, buffers.getFirst().array(), "the array itself");
            assertEquals(bytes.length, buffers.getFirst().remaining());
        }
        body.wipe();
        assertArrayEquals(new byte[bytes.length], bytes);
    }

    @Test
    void thatAnEmptyFormEndsWithNoBuffer() {
        assertEquals(List.of(), published((HttpRequest.BodyPublisher) RequestBodies.form(new byte[0]).publisher()));
    }

    // a request of no buffer is an error (Reactive Streams 3.9), and nothing is published after it
    @Test
    void thatARequestOfNoBufferFails() {
        List<Object> signals = new ArrayList<>();
        RequestBodies.form(SECRET.getBytes(StandardCharsets.UTF_8)).publisher().subscribe(new Flow.Subscriber<>() {
            @Override
            public void onSubscribe(Flow.Subscription subscription) {
                subscription.request(0);
                subscription.request(1);
            }

            @Override
            public void onNext(ByteBuffer buffer) {
                signals.add(buffer);
            }

            @Override
            public void onError(Throwable throwable) {
                signals.add(throwable);
            }

            @Override
            public void onComplete() {
                signals.add("complete");
            }
        });
        assertEquals(1, signals.size(), signals::toString);
        assertTrue(signals.getFirst() instanceof IllegalArgumentException, signals::toString);
    }

    // the buffers a subscriber gets, which has completed
    private static List<ByteBuffer> published(HttpRequest.BodyPublisher publisher) {
        List<ByteBuffer> buffers = new ArrayList<>();
        boolean[] completed = new boolean[1];
        publisher.subscribe(new Flow.Subscriber<>() {
            @Override
            public void onSubscribe(Flow.Subscription subscription) {
                subscription.request(1);
            }

            @Override
            public void onNext(ByteBuffer buffer) {
                buffers.add(buffer);
            }

            @Override
            public void onError(Throwable throwable) {
                throw new AssertionError(throwable);
            }

            @Override
            public void onComplete() {
                completed[0] = true;
            }
        });
        assertTrue(completed[0]);
        return buffers;
    }
}
