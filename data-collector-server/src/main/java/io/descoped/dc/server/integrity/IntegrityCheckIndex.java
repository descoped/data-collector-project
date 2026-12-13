package io.descoped.dc.server.integrity;

import io.descoped.dc.server.db.DirectByteBufferPool;
import io.descoped.dc.server.db.LmdbEnvironment;
import io.descoped.dc.server.db.SequenceKey;
import org.lmdbjava.CursorIterable;
import org.lmdbjava.Dbi;
import org.lmdbjava.Txn;

import java.nio.ByteBuffer;
import java.nio.file.Path;
import java.util.Iterator;
import java.util.Queue;
import java.util.UUID;
import java.util.concurrent.LinkedBlockingDeque;
import java.util.function.BiConsumer;

/**
 * The LMDB index of a topic's positions, written in batches.
 */
public class IntegrityCheckIndex implements AutoCloseable {

    static int BUFFER_POOL_SIZE = 1001;

    private final LmdbEnvironment lmdbEnvironment;
    private final DirectByteBufferPool keyBufferPool;
    private final Dbi<ByteBuffer> sequenceDb;
    private final Queue<Tuple<ByteBuffer, ByteBuffer>> bufferQueue;

    /**
     * Creates the index.
     *
     * @param lmdbEnvironment the environment the index is kept in
     */
    public IntegrityCheckIndex(LmdbEnvironment lmdbEnvironment) {
        this.lmdbEnvironment = lmdbEnvironment;
        this.keyBufferPool = new DirectByteBufferPool(BUFFER_POOL_SIZE, SequenceKey.KEY_BYTES);
        this.bufferQueue = new LinkedBlockingDeque<>(BUFFER_POOL_SIZE - 1);
        this.sequenceDb = lmdbEnvironment.open();
    }

    /**
     * The index's directory.
     *
     * @return the directory
     */
    public Path getDatabaseDir() {
        return lmdbEnvironment.getDatabaseDir();
    }

    /**
     * Writes the queued positions to the index.
     */
    public void commitQueue() {
        try (Txn<ByteBuffer> txn = lmdbEnvironment.env().txnWrite()) {
            Tuple<ByteBuffer, ByteBuffer> buffer;
            while ((buffer = bufferQueue.poll()) != null) {
                try {
                    sequenceDb.put(txn, buffer.getKey(), buffer.getValue());
                } finally {
                    keyBufferPool.release(buffer.getKey());
                }
            }
            txn.commit();
        }
    }

    /**
     * Queues a position and its message id: the key is the position's hash and the id, the value the position, so a
     * position of any length the store accepts is indexed.
     *
     * @param id       the message id
     * @param position the position
     */
    public void writeSequence(UUID id, String position) {
        SequenceKey sequenceKey = new SequenceKey(id, position);
        ByteBuffer keyBuffer = sequenceKey.toByteBuffer(keyBufferPool.acquire());
        ByteBuffer valueBuffer = sequenceKey.positionToByteBuffer();
        if (!bufferQueue.offer(new Tuple<>(keyBuffer, valueBuffer))) {
            commitQueue();
            // try to re-offer buffer after queue reach max capacity
            if (!bufferQueue.offer(new Tuple<>(keyBuffer, valueBuffer))) {
                throw new IllegalStateException("Buffers was not added to bufferQueue!");
            }
        }
    }

    /**
     * Visits the index in key order.
     *
     * @param visit called with each key, and whether more follow
     */
    public void readSequence(BiConsumer<SequenceKey, Boolean> visit) {
        try (Txn<ByteBuffer> txn = lmdbEnvironment.env().txnRead()) {
            Iterator<CursorIterable.KeyVal<ByteBuffer>> it = sequenceDb.iterate(txn).iterator();
            while (it.hasNext()) {
                CursorIterable.KeyVal<ByteBuffer> next = it.next();
                SequenceKey sequenceKey = SequenceKey.fromByteBuffers(next.key(), next.val());
                visit.accept(sequenceKey, it.hasNext());
            }
        }
    }

    @Override
    public void close() {
        commitQueue();
        keyBufferPool.close();
    }

}
