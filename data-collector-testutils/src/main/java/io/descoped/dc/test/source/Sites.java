package io.descoped.dc.test.source;

import io.descoped.dc.testkit.simulator.SimulatedSite;
import io.descoped.dc.testkit.simulator.SourceHost;

import java.util.Arrays;
import java.util.Objects;
import java.util.stream.Collectors;

/**
 * A web site of the test kit ({@link SimulatedSite}) on a host of a test, for a worker the test builds itself: the
 * site is served under {@value #NAME}, and each origin's requests are sent to it with its host as the first element
 * of their path, which the site reads as the request's origin ({@code https}). So every origin a test names is the
 * site's, also one it laid out no page of, which answers {@code 404}. A case of the kit serves a site for the origins
 * of its pages instead ({@code SpecificationCase.serve}).
 */
public final class Sites {

    /**
     * The name a site is served under on its host.
     */
    public static final String NAME = "site";

    private Sites() {
    }

    /**
     * Starts a host on the loopback address that serves a site under {@value #NAME}; the caller closes it.
     *
     * @param site the site
     * @return the host
     */
    public static SourceHost serve(SimulatedSite site) {
        return SourceHost.start().serve(NAME, Objects.requireNonNull(site, "site"));
    }

    /**
     * The host mapping that sends each origin to the site a host serves under {@value #NAME}.
     *
     * @param host    the host
     * @param origins the origins, such as {@code https://www.site.test}; each {@code https}
     * @return the pairs of {@code data.collector.http.host-mapping}, joined with {@code ;}
     * @throws IllegalArgumentException when an origin is not {@code https}
     */
    public static String mapping(SourceHost host, String... origins) {
        String site = host.url(NAME);
        return Arrays.stream(origins)
                .map(origin -> {
                    if (!origin.startsWith("https://")) {
                        throw new IllegalArgumentException("A site's origin is https: " + origin);
                    }
                    return origin + "=" + site + "/" + origin.substring("https://".length());
                })
                .collect(Collectors.joining(";"));
    }
}
