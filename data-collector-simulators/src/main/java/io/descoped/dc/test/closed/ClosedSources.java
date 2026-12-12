package io.descoped.dc.test.closed;

import io.descoped.dc.test.simulator.SimulatedSource;
import io.descoped.dc.test.simulator.SimulatedSources;

import java.util.Map;

/**
 * Maskinporten, the issuer of Digdir that tests cannot reach, served by the test server under
 * {@code /simulated/maskinporten/} once this module is on the test's class path, for the collectors still on the test
 * server (altinn3, freg and toll-tvinn), each of which takes its tokens from this one. It follows Digdir's public
 * documentation. dc's own tests use the module {@code io.descoped.dc.simulator.maskinporten}, which a case of the
 * test kit serves. A specification runs against it unedited, with {@code data.collector.http.hostMapping}
 * from {@link MaskinportenSimulator#hostMapping}.
 */
public final class ClosedSources implements SimulatedSources {

    private static final MaskinportenSimulator MASKINPORTEN = new MaskinportenSimulator();

    /**
     * Creates the service; the test server creates it.
     */
    public ClosedSources() {
        // the source is one in the JVM
    }

    @Override
    public Map<String, SimulatedSource> sources() {
        return Map.of(MaskinportenSimulator.NAME, MASKINPORTEN);
    }

    /**
     * The simulated Maskinporten token endpoint, to read the grants it saw.
     *
     * @return the endpoint
     */
    public static MaskinportenSimulator maskinporten() {
        return MASKINPORTEN;
    }
}
