package io.descoped.dc.testkit.simulator;

import java.io.IOException;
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
     * Writes the answer, once.
     *
     * @param status  the status code
     * @param headers the headers, each name with its one value
     * @param body    the body, empty for none
     * @throws IOException when the answer cannot be written
     */
    void answer(int status, Map<String, String> headers, byte[] body) throws IOException;
}
