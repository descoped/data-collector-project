package io.descoped.dc.collectors.toll;

import io.descoped.dc.test.closed.ClosedSources;
import io.descoped.dc.test.simulator.SimulatedSource;
import io.descoped.dc.test.simulator.SimulatedSources;

import java.util.Map;

/**
 * The simulated Toll clearance feed, served by the test server under {@code /simulated/toll/} once this collector's
 * tests run. Its tokens are those of the simulated Maskinporten of {@code data-collector-simulators}, which serves itself.
 */
public final class TollSources implements SimulatedSources {

    private static final TollSimulator SOURCE = new TollSimulator(ClosedSources.maskinporten());

    /**
     * Creates the service; the test server creates it.
     */
    public TollSources() {
        // the source is one in the JVM
    }

    @Override
    public Map<String, SimulatedSource> sources() {
        return Map.of(TollSimulator.NAME, SOURCE);
    }

    /**
     * The simulated source, to read the requests it saw.
     *
     * @return the source
     */
    public static TollSimulator toll() {
        return SOURCE;
    }
}
