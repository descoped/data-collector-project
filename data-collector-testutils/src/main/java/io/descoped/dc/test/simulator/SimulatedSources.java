package io.descoped.dc.test.simulator;

import java.util.Map;

/**
 * Simulated sources that another module of tests gives the test server, beside those of {@link Simulator}: a
 * {@link java.util.ServiceLoader} service, registered in
 * {@code META-INF/services/io.descoped.dc.test.simulator.SimulatedSources} on the class path. Each source is served
 * under {@code /simulated/<name>/}.
 */
public interface SimulatedSources {

    /**
     * The sources by their names. A name another source has fails the test server's first request to a simulated
     * source.
     *
     * @return the sources
     */
    Map<String, SimulatedSource> sources();
}
