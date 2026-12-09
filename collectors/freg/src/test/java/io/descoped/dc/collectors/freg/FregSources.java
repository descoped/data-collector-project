package io.descoped.dc.collectors.freg;

import io.descoped.dc.test.closed.ClosedSources;
import io.descoped.dc.test.simulator.SimulatedSource;
import io.descoped.dc.test.simulator.SimulatedSources;

import java.util.Map;

/**
 * The simulated Folkeregisteret, served by the test server under {@code /simulated/freg/} once this collector's
 * tests run. Its tokens are those of the simulated Maskinporten of {@code data-collector-simulators}, which serves itself.
 */
public final class FregSources implements SimulatedSources {

    private static final FregSimulator SOURCE = new FregSimulator(ClosedSources.maskinporten());

    /**
     * Creates the service; the test server creates it.
     */
    public FregSources() {
        // the source is one in the JVM
    }

    @Override
    public Map<String, SimulatedSource> sources() {
        return Map.of(FregSimulator.NAME, SOURCE);
    }

    /**
     * The simulated source, to read the requests it saw.
     *
     * @return the source
     */
    public static FregSimulator freg() {
        return SOURCE;
    }
}
