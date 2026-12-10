package io.descoped.dc.test.simulator;

import io.descoped.dc.test.server.TestUriResolver;
import io.descoped.dc.testkit.simulator.ScriptedSource;

import java.util.HashMap;
import java.util.Map;
import java.util.ServiceLoader;

/**
 * The simulated sources of the test server, served under {@code /simulated/<source>/}: {@link ScriptedSource}, a
 * source a test scripts for one case; {@link SimulatedSite}, a web site a test lays out for a crawl; and
 * {@link OAuthProvider}, an authorization server a test scripts. Another module of tests adds sources of its own with
 * {@link SimulatedSources}. A specification runs against a source unedited, with
 * {@code data.collector.http.hostMapping} from {@link #hostMapping}.
 */
public final class Simulator {

    /**
     * The test server path the simulated sources are served under.
     */
    public static final String CONTEXT_PATH = "/simulated";

    private static final ScriptedSource SCRIPTED = new ScriptedSource();
    private static final OAuthProvider OAUTH = new OAuthProvider();
    private static final SimulatedSite SITE = new SimulatedSite();

    private Simulator() {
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

    // the source of a name, those of other modules of tests among them, which are read at the first request
    static SimulatedSource source(String name) {
        return Sources.BY_NAME.get(name);
    }

    private static final class Sources {

        static final Map<String, SimulatedSource> BY_NAME = load();

        private static Map<String, SimulatedSource> load() {
            Map<String, SimulatedSource> sources = new HashMap<>(Map.of(
                    ScriptedSource.NAME, new HostedSource(SCRIPTED),
                    OAuthProvider.NAME, OAUTH,
                    SimulatedSite.NAME, SITE));
            for (SimulatedSources more : ServiceLoader.load(SimulatedSources.class, Simulator.class.getClassLoader())) {
                more.sources().forEach((name, source) -> {
                    if (sources.put(name, source) != null) {
                        throw new IllegalStateException("Two simulated sources are named " + name);
                    }
                });
            }
            return Map.copyOf(sources);
        }
    }

    /**
     * The base URL of a simulated source on the test server.
     *
     * @param testServer the test server
     * @param source     the source's name, such as {@code scripted}
     * @return the base URL
     */
    public static String baseURL(TestUriResolver testServer, String source) {
        return testServer.testURL(CONTEXT_PATH + "/" + source);
    }

    /**
     * One pair of the host mapping setting: the source's origin, sent to the simulated source.
     *
     * @param testServer the test server
     * @param origin     the origin, such as {@code https://api.example.com}
     * @param source     the source's name
     * @return the pair, {@code origin=baseURL}; join several with {@code ;}
     */
    public static String hostMapping(TestUriResolver testServer, String origin, String source) {
        return origin + "=" + baseURL(testServer, source);
    }
}
