package io.descoped.dc.collectors.altinn3;

import io.descoped.dc.test.closed.ClosedSources;
import io.descoped.dc.test.simulator.SimulatedSource;
import io.descoped.dc.test.simulator.SimulatedSources;

import java.util.Map;

/**
 * The simulated Altinn 3 platform, served by the test server under {@code /simulated/altinn/} once this collector's
 * tests run. Its tokens are those of the simulated Maskinporten of {@code data-collector-simulators}, which serves itself.
 */
public final class AltinnSources implements SimulatedSources {

    private static final AltinnSimulator SOURCE = new AltinnSimulator(ClosedSources.maskinporten());

    /**
     * Creates the service; the test server creates it.
     */
    public AltinnSources() {
        // the source is one in the JVM
    }

    @Override
    public Map<String, SimulatedSource> sources() {
        return Map.of(AltinnSimulator.NAME, SOURCE);
    }

    /**
     * The simulated source, to read the requests it saw.
     *
     * @return the source
     */
    public static AltinnSimulator altinn() {
        return SOURCE;
    }
}
