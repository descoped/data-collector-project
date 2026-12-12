package io.descoped.dc.testkit.simulator;

import java.io.IOException;
import java.io.OutputStream;
import java.util.List;
import java.util.Map;

/**
 * One request to a simulated source, as its host gives it, and the one answer the source writes back. A host of
 * simulated sources ({@link SourceHost}, or a test server of another kind) makes one for each request.
 * <p>
 * Stable, as a part of the test kit (docs/developer/testkit.md): from the first SDK release a minor version only adds
 * to it.
 */
public interface SourceExchange {

    /**
     * The request's method, such as {@code GET}.
     *
     * @return the method
     */
    String method();

    /**
     * The request's path below the source's base path and its query, as sent: {@code /items?page=1}.
     *
     * @return the target
     */
    String target();

    /**
     * The origin the request was sent to, where the host knows it: a case of the test kit serves a source for each of
     * its origins ({@link SimulatedSource#origins()}) and tells it which one a request is for.
     *
     * @return the origin, such as {@code https://api.example.com}, or {@code null} when the host does not know it
     */
    default String origin() {
        return null;
    }

    /**
     * The request's headers, each name as the host gives it with its values in order.
     *
     * @return the headers
     */
    Map<String, List<String>> headers();

    /**
     * The request's body.
     *
     * @return the body, empty when there is none
     */
    byte[] body();

    /**
     * Whether the client has closed the connection before its answer, which a host tells where it can.
     *
     * @return {@code true} when the host knows that the client gave up; {@code false} when it did not, or the host
     *         cannot tell
     */
    boolean closedByTheClient();

    /**
     * Writes the answer, once. A {@code Connection: close} among the headers ends the connection after it, and a
     * {@code HEAD} keeps the {@code Content-Length} the headers give.
     *
     * @param status  the status code
     * @param headers the headers, each name with its values, written once for each value (two {@code Set-Cookie})
     * @param body    the body, empty for none
     * @throws IOException              when the answer cannot be written
     * @throws IllegalArgumentException when a header's name or value holds a CR or an LF
     */
    void answer(int status, Map<String, List<String>> headers, byte[] body) throws IOException;

    /**
     * Starts an answer whose body the source writes as it likes: in pieces with pauses between (a body that trickles,
     * for a timeout), or cut short with {@link #abort()} (a failure in the middle of a body). With a
     * {@code Content-Length} among the headers the bytes go as they are, and a body that ends short of it ends the
     * connection; without one the body is chunked. Closing the stream ends the answer.
     *
     * @param status  the status code
     * @param headers the headers, each name with its values
     * @return the body, to write and close
     * @throws IOException              when the head of the answer cannot be written
     * @throws IllegalArgumentException when a header's name or value holds a CR or an LF
     */
    OutputStream stream(int status, Map<String, List<String>> headers) throws IOException;

    /**
     * Ends the connection without an answer, or in the middle of the body of one, as a server that fails does: the
     * client sees no answer, or a body cut short.
     */
    void abort();
}
