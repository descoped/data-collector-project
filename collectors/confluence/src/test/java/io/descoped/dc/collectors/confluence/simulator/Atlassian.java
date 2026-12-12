package io.descoped.dc.collectors.confluence.simulator;

import io.descoped.dc.testkit.simulator.SimulatedSource;

/**
 * The simulated Atlassian of one test: the issuer ({@link AtlassianIssuer}), the Confluence gateway
 * ({@link ConfluenceGateway}) and the file host ({@link ConfluenceFiles}), each a simulated source of its own origins,
 * with the made-up site they serve ({@link ConfluenceSite}), its quota ({@link Points}) and its clock
 * ({@link SimulatedClock}), which a case gives its workers too ({@code SpecificationCase.clock}). A test makes its own
 * and serves {@link #sources()} ({@code SpecificationCase.serve}); nothing is shared between tests.
 */
public final class Atlassian {

    private final SimulatedClock clock = new SimulatedClock();
    private final ConfluenceSite site = new ConfluenceSite(clock);
    private final Points points = new Points(clock);
    private final AtlassianIssuer issuer = new AtlassianIssuer();
    private final ConfluenceGateway gateway = new ConfluenceGateway(site, points, issuer);
    private final ConfluenceFiles files = new ConfluenceFiles(site, issuer);

    /**
     * The simulated Atlassian, its site as made and its clock the machine's.
     */
    public Atlassian() {
        // each part is made above
    }

    /**
     * The sources a case serves: the issuer, the gateway and the file host.
     *
     * @return the sources
     */
    public SimulatedSource[] sources() {
        return new SimulatedSource[]{issuer, gateway, files};
    }

    /**
     * The issuer.
     *
     * @return the issuer
     */
    public AtlassianIssuer issuer() {
        return issuer;
    }

    /**
     * The gateway.
     *
     * @return the gateway
     */
    public ConfluenceGateway gateway() {
        return gateway;
    }

    /**
     * The file host.
     *
     * @return the file host
     */
    public ConfluenceFiles files() {
        return files;
    }

    /**
     * The made-up site.
     *
     * @return the site
     */
    public ConfluenceSite site() {
        return site;
    }

    /**
     * The quota of points.
     *
     * @return the quota
     */
    public Points points() {
        return points;
    }

    /**
     * The simulator's clock.
     *
     * @return the clock
     */
    public SimulatedClock clock() {
        return clock;
    }
}
