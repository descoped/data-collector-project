package io.descoped.dc.test.closed;

import io.descoped.dc.test.simulator.SimulatedSource;
import io.descoped.dc.test.simulator.SimulatedSources;

import java.util.Map;

/**
 * The simulated closed sources: sources dc's examples read but tests cannot reach, served by the test server under
 * {@code /simulated/<source>/} with made-up data, once this module is on the test's class path. A source that has
 * public API documentation follows it, and says which; the others follow the shape the specification expects and are
 * regression only. A specification runs against a source unedited, with {@code data.collector.http.hostMapping} from
 * {@link io.descoped.dc.test.simulator.Simulator#hostMapping}.
 */
public final class ClosedSources implements SimulatedSources {

    private static final MaskinportenSimulator MASKINPORTEN = new MaskinportenSimulator();
    private static final TollSimulator TOLL = new TollSimulator(MASKINPORTEN);
    private static final FregSimulator FREG = new FregSimulator(MASKINPORTEN);
    private static final SiriusSimulator SIRIUS = new SiriusSimulator();
    private static final AltinnSimulator ALTINN = new AltinnSimulator(MASKINPORTEN);
    private static final MoveItSimulator MOVEIT = new MoveItSimulator();

    /**
     * Creates the service; the test server creates it.
     */
    public ClosedSources() {
        // the sources are one each in the JVM
    }

    @Override
    public Map<String, SimulatedSource> sources() {
        return Map.of(
                MaskinportenSimulator.NAME, MASKINPORTEN,
                TollSimulator.NAME, TOLL,
                FregSimulator.NAME, FREG,
                SiriusSimulator.NAME, SIRIUS,
                AltinnSimulator.NAME, ALTINN,
                MoveItSimulator.NAME, MOVEIT);
    }

    /**
     * The simulated Maskinporten token endpoint, to read the grants it saw.
     *
     * @return the endpoint
     */
    public static MaskinportenSimulator maskinporten() {
        return MASKINPORTEN;
    }

    /**
     * The simulated Folkeregisteret, to read the requests it saw.
     *
     * @return the register
     */
    public static FregSimulator freg() {
        return FREG;
    }

    /**
     * The simulated Sirius tax return sharing, to read the requests it saw.
     *
     * @return the source
     */
    public static SiriusSimulator sirius() {
        return SIRIUS;
    }

    /**
     * The simulated Altinn 3 platform, to read the requests it saw.
     *
     * @return the source
     */
    public static AltinnSimulator altinn() {
        return ALTINN;
    }

    /**
     * The simulated MOVEit Transfer, to read the requests it saw.
     *
     * @return the source
     */
    public static MoveItSimulator moveIt() {
        return MOVEIT;
    }

    /**
     * The simulated Toll clearance feed, to read the requests it saw.
     *
     * @return the feed
     */
    public static TollSimulator toll() {
        return TOLL;
    }
}
