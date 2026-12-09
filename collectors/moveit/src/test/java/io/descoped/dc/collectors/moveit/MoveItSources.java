package io.descoped.dc.collectors.moveit;

import io.descoped.dc.test.simulator.SimulatedSource;
import io.descoped.dc.test.simulator.SimulatedSources;

import java.util.Map;

/**
 * The simulated MOVEit Transfer, served by the test server under {@code /simulated/moveit/} once this collector's
 * tests run.
 */
public final class MoveItSources implements SimulatedSources {

    private static final MoveItSimulator SOURCE = new MoveItSimulator();

    /**
     * Creates the service; the test server creates it.
     */
    public MoveItSources() {
        // the source is one in the JVM
    }

    @Override
    public Map<String, SimulatedSource> sources() {
        return Map.of(MoveItSimulator.NAME, SOURCE);
    }

    /**
     * The simulated source, to read the requests it saw.
     *
     * @return the source
     */
    public static MoveItSimulator moveIt() {
        return SOURCE;
    }
}
