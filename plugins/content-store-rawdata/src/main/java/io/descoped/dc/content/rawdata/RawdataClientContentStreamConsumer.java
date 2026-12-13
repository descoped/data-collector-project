package io.descoped.dc.content.rawdata;

import io.descoped.dc.api.content.ClosedContentStreamException;
import io.descoped.dc.api.content.ContentStreamBuffer;
import io.descoped.dc.api.content.ContentStreamConsumer;
import io.descoped.rawdata.api.RawdataConsumer;

import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

/**
 * A consumer of a rawdata-client topic, on a rawdata consumer of its own.
 */
public class RawdataClientContentStreamConsumer implements ContentStreamConsumer {

    private final RawdataConsumer consumer;
    private final Consumer<RawdataClientContentStreamConsumer> left;
    private final AtomicBoolean closed = new AtomicBoolean(false);

    /**
     * Creates the consumer.
     *
     * @param consumer the rawdata consumer, this consumer's own
     * @param left     called with this consumer when it is closed
     */
    public RawdataClientContentStreamConsumer(RawdataConsumer consumer,
                                              Consumer<RawdataClientContentStreamConsumer> left) {
        this.consumer = consumer;
        this.left = left;
    }

    @Override
    public String topic() {
        return consumer.topic();
    }

    @Override
    public ContentStreamBuffer receive(int timeout, TimeUnit unit) throws InterruptedException, ClosedContentStreamException {
        if (isClosed()) {
            throw new ClosedContentStreamException();
        }
        return RawdataClientContentStreamBuffer.of(consumer.receive(timeout, unit));
    }

    @Override
    public void seek(long timestamp) {
        if (isClosed()) {
            throw new ClosedContentStreamException();
        }
        consumer.seek(timestamp);
    }

    @Override
    public boolean isClosed() {
        return consumer.isClosed();
    }

    @Override
    public void close() {
        if (closed.compareAndSet(false, true)) {
            left.accept(this);
            consumer.close();
        }
    }
}
