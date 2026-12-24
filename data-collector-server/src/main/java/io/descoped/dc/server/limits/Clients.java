package io.descoped.dc.server.limits;

import io.undertow.connector.PooledByteBuffer;
import io.undertow.server.AbstractServerConnection;
import io.undertow.server.HttpServerExchange;

import java.io.IOException;

/**
 * Whether the client of a request that waited is still there. Undertow does not read a connection while its request is
 * handled, so it learns of a client that closed it only when it writes, and not even then when the bytes fit in the
 * socket's buffer.
 */
final class Clients {

    private Clients() {
    }

    /**
     * Whether the client closed its connection. The request's body has been read, so what the connection still gives is
     * its end, or the start of a further request, which is kept for Undertow to read.
     *
     * @param exchange the exchange, dispatched, its request read
     * @return {@code true} when nobody reads the response
     */
    static boolean isGone(HttpServerExchange exchange) {
        if (!exchange.getConnection().isOpen()) {
            return true;
        }
        if (!(exchange.getConnection() instanceof AbstractServerConnection connection)
                || connection.getExtraBytes() != null) {
            return false;
        }
        PooledByteBuffer pooled = connection.getByteBufferPool().allocate();
        boolean kept = false;
        try {
            int read = connection.getOriginalSourceConduit().read(pooled.getBuffer());
            if (read > 0) {
                pooled.getBuffer().flip();
                connection.setExtraBytes(pooled);
                kept = true;
            }
            return read < 0;
        } catch (IOException _) {
            return true;
        } finally {
            if (!kept) {
                pooled.close();
            }
        }
    }
}
