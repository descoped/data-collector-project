package io.descoped.dc.core.executor;

import java.net.URI;
import java.util.Optional;

/**
 * Which origins a run may not reach, as the application that embeds dc says
 * ({@link Worker.WorkerBuilder#destinationCheck}).
 * <p>
 * It is asked before anything is sent to an origin, and before its name is resolved: for every request of the run and
 * each hop of a redirect, the requests of a login (an {@code oauth} issuer's metadata and token endpoint too),
 * {@code robots.txt} and sitemaps, the URLs a journey opens (the issuer's authorization endpoint too, before a request
 * is pushed to it), the request a fetcher of a plug-in is given and the URL it ends on, and each URL such a fetcher
 * asks dc about
 * ({@link io.descoped.dc.api.fetch.FetcherContext#mayReach}). A reason fails the request with
 * {@code address.refused}, and the reason is part of its message. A check that throws refuses.
 * <p>
 * It can only refuse. An origin it lets through is held to dc's guard against loopback, private, link-local and
 * metadata addresses as without it, so it is no way around that guard.
 * <p>
 * What it does not see: an origin the setting {@code data.collector.http.host-mapping} sends elsewhere is not asked
 * about, as dc never connects to it; a fetcher of a plug-in, to which that setting does not apply, connects by its
 * own means; in a journey, the browser follows its own redirects and loads what its pages ask for, behind the
 * operator's egress filter; and what a function, a signer, a processor, a content store or a secrets provider connects
 * to by itself is its own.
 * <p>
 * It is called from the threads of the run, several at once.
 */
@FunctionalInterface
public interface DestinationCheck {

    /**
     * Why a run may not reach an origin.
     *
     * @param origin the scheme, the host and a port that is not the scheme's own, never a path or a query; its
     *               {@link URI#getHost()} is {@code null} for a host that {@link URI} does not read as one
     * @return the reason, in words, or empty when the origin may be reached
     */
    Optional<String> refusal(URI origin);
}
