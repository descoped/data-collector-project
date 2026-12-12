package io.descoped.dc.testkit.simulator;

import java.io.IOException;
import java.util.List;

/**
 * A source a test simulates: it answers the requests its host gives it, whatever the host's server is. The scripted
 * source ({@link ScriptedSource}) is one; a plug-in's simulator of the product it reads may be another.
 * <p>
 * A source may say which origins it answers for ({@link #origins()}): a case of the test kit then serves it on a host
 * of its own and sends a text's requests for those origins to it ({@code SpecificationCase.serve}), each request
 * telling the origin it was sent to ({@link SourceExchange#origin()}).
 * <p>
 * Stable, as a part of the test kit (docs/developer/testkit.md): from the first SDK release a minor version only adds
 * to it.
 */
@FunctionalInterface
public interface SimulatedSource {

    /**
     * Answers one request. The host calls it on a thread of its own for each request, so it may block.
     *
     * @param exchange the request and where its answer goes
     * @throws IOException when the request cannot be read or the answer cannot be written
     */
    void serve(SourceExchange exchange) throws IOException;

    /**
     * The origins the source answers for, such as {@code https://api.example.com}: a scheme, a host and a port that is
     * not the scheme's own, with no path. A case asks for them each time it builds a worker, so a source may answer for
     * more origins once the test has laid it out.
     *
     * @return the origins; none by default, for a source a test maps itself
     */
    default List<String> origins() {
        return List.of();
    }
}
