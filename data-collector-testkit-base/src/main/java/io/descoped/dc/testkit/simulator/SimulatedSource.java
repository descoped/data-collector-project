package io.descoped.dc.testkit.simulator;

import java.io.IOException;

/**
 * A source a test simulates: it answers the requests its host gives it, whatever the host's server is. The scripted
 * source ({@link ScriptedSource}) is one; a plug-in's simulator of the product it reads may be another.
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
}
