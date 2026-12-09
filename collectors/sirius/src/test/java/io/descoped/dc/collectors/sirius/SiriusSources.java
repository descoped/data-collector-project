package io.descoped.dc.collectors.sirius;

import io.descoped.dc.test.simulator.SimulatedSource;
import io.descoped.dc.test.simulator.SimulatedSources;

import java.util.Map;

/**
 * The simulated Sirius tax return sharing, served by the test server under {@code /simulated/sirius/} once this collector's
 * tests run.
 */
public final class SiriusSources implements SimulatedSources {

    private static final SiriusSimulator SOURCE = new SiriusSimulator();

    /**
     * Creates the service; the test server creates it.
     */
    public SiriusSources() {
        // the source is one in the JVM
    }

    @Override
    public Map<String, SimulatedSource> sources() {
        return Map.of(SiriusSimulator.NAME, SOURCE);
    }

    /**
     * The simulated source, to read the requests it saw.
     *
     * @return the source
     */
    public static SiriusSimulator sirius() {
        return SOURCE;
    }
}
