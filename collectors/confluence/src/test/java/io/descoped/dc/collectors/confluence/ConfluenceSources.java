package io.descoped.dc.collectors.confluence;

import io.descoped.dc.test.simulator.SimulatedSource;
import io.descoped.dc.test.simulator.SimulatedSources;
import io.descoped.dc.test.simulator.Simulator;
import io.descoped.dc.test.server.TestUriResolver;

import java.util.Map;

/**
 * The simulated Atlassian, served by the test server under {@code /simulated/} once this collector's tests run: the
 * issuer ({@link AtlassianIssuer}), the Confluence gateway ({@link ConfluenceSimulator}) and the file host
 * ({@link ConfluenceFiles}), each under a name of its own, with the made-up site they serve ({@link ConfluenceSite}),
 * its quota ({@link Points}) and its clock ({@link SimulatedClock}). {@link #hostMapping} sends the three origins the
 * specifications reach to them.
 */
public final class ConfluenceSources implements SimulatedSources {

    private static final SimulatedClock CLOCK = new SimulatedClock();
    private static final ConfluenceSite SITE = new ConfluenceSite(CLOCK);
    private static final Points POINTS = new Points(CLOCK);
    private static final AtlassianIssuer ISSUER = new AtlassianIssuer();
    private static final ConfluenceSimulator CONFLUENCE = new ConfluenceSimulator(SITE, POINTS, ISSUER);
    private static final ConfluenceFiles FILES = new ConfluenceFiles(SITE, ISSUER);

    /**
     * Creates the service; the test server creates it.
     */
    public ConfluenceSources() {
        // the sources are one in the JVM
    }

    @Override
    public Map<String, SimulatedSource> sources() {
        return Map.of(AtlassianIssuer.NAME, ISSUER, ConfluenceSimulator.NAME, CONFLUENCE, ConfluenceFiles.NAME, FILES);
    }

    /**
     * The issuer.
     *
     * @return the issuer
     */
    public static AtlassianIssuer issuer() {
        return ISSUER;
    }

    /**
     * The gateway.
     *
     * @return the gateway
     */
    public static ConfluenceSimulator confluence() {
        return CONFLUENCE;
    }

    /**
     * The file host.
     *
     * @return the file host
     */
    public static ConfluenceFiles files() {
        return FILES;
    }

    /**
     * The made-up site.
     *
     * @return the site
     */
    public static ConfluenceSite site() {
        return SITE;
    }

    /**
     * The quota of points.
     *
     * @return the quota
     */
    public static Points points() {
        return POINTS;
    }

    /**
     * The simulator's clock.
     *
     * @return the clock
     */
    public static SimulatedClock clock() {
        return CLOCK;
    }

    /**
     * Puts everything back as it was made: the site, the quota, the clock, the requests each source saw.
     */
    public static void reset() {
        CLOCK.reset();
        SITE.reset();
        POINTS.reset();
        ISSUER.reset();
        CONFLUENCE.reset();
        FILES.reset();
    }

    /**
     * The pairs of the host mapping setting that send the issuer, the gateway and the file host here.
     *
     * @param testServer the test server
     * @return the pairs, joined with {@code ;}
     */
    public static String hostMapping(TestUriResolver testServer) {
        return String.join(";",
                Simulator.hostMapping(testServer, AtlassianIssuer.ISSUER, AtlassianIssuer.NAME),
                Simulator.hostMapping(testServer, "https://api.atlassian.com", ConfluenceSimulator.NAME),
                Simulator.hostMapping(testServer, ConfluenceSite.FILE_HOST, ConfluenceFiles.NAME));
    }
}
