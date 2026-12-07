package io.descoped.dc.test.simulator;

import io.descoped.dc.test.server.TestUriResolver;

import java.util.Map;

/**
 * The simulated closed sources (plan row 0.7): sources dc's examples read but tests cannot reach, served by the test
 * server under {@code /simulated/<source>/} with made-up data. A source that has public API documentation follows it,
 * and says which; the others follow the shape the specification expects and are regression only. A specification runs
 * against a source unedited, with {@code data.collector.http.hostMapping} from {@link #hostMapping}.
 * <p>
 * Beside them is {@link ScriptedSource}, a source a test scripts for one case: the engine tests that are written as
 * the text of a specification run against it; and {@link SimulatedSite}, a web site a test lays out for a crawl.
 */
public final class Simulator {

    /**
     * The test server path the simulated sources are served under.
     */
    public static final String CONTEXT_PATH = "/simulated";

    private static final MaskinportenSimulator MASKINPORTEN = new MaskinportenSimulator();
    private static final TollSimulator TOLL = new TollSimulator(MASKINPORTEN);
    private static final FregSimulator FREG = new FregSimulator(MASKINPORTEN);
    private static final SiriusSimulator SIRIUS = new SiriusSimulator();
    private static final AltinnSimulator ALTINN = new AltinnSimulator(MASKINPORTEN);
    private static final MoveItSimulator MOVEIT = new MoveItSimulator();
    private static final ScriptedSource SCRIPTED = new ScriptedSource();
    private static final OAuthProvider OAUTH = new OAuthProvider();
    private static final SimulatedSite SITE = new SimulatedSite();

    static final Map<String, SimulatedSource> SOURCES = Map.of(
            MaskinportenSimulator.NAME, MASKINPORTEN,
            TollSimulator.NAME, TOLL,
            FregSimulator.NAME, FREG,
            SiriusSimulator.NAME, SIRIUS,
            AltinnSimulator.NAME, ALTINN,
            MoveItSimulator.NAME, MOVEIT,
            ScriptedSource.NAME, SCRIPTED,
            OAuthProvider.NAME, OAUTH,
            SimulatedSite.NAME, SITE);

    private Simulator() {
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

    /**
     * The source a test scripts for one case.
     *
     * @return the source
     */
    public static ScriptedSource scripted() {
        return SCRIPTED;
    }

    /**
     * The web site a test lays out for a crawl ({@code crawl 1}).
     *
     * @return the site
     */
    public static SimulatedSite site() {
        return SITE;
    }

    /**
     * The OAuth 2.0 authorization server a test scripts, for the logins of {@code auth 1}.
     *
     * @return the provider
     */
    public static OAuthProvider oauth() {
        return OAUTH;
    }

    /**
     * The base URL of a simulated source on the test server.
     *
     * @param testServer the test server
     * @param source     the source's name, such as {@code maskinporten}
     * @return the base URL
     */
    public static String baseURL(TestUriResolver testServer, String source) {
        return testServer.testURL(CONTEXT_PATH + "/" + source);
    }

    /**
     * One pair of the host mapping setting: the source's origin, sent to the simulated source.
     *
     * @param testServer the test server
     * @param origin     the origin, such as {@code https://api-test.toll.no}
     * @param source     the source's name
     * @return the pair, {@code origin=baseURL}; join several with {@code ;}
     */
    public static String hostMapping(TestUriResolver testServer, String origin, String source) {
        return origin + "=" + baseURL(testServer, source);
    }
}
