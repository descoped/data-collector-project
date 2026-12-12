package io.descoped.dc.api.fetch;

import java.net.URI;
import java.time.Duration;

/**
 * dc's host limiter, as a fetcher meets it for a request it makes of its own while it fetches an attempt dc gave it (a
 * script, a style, an image or a {@code fetch} of a page a browser renders, each hop of its redirects): the request
 * waits until the limiter of its host lets it start, and gives back what it took when its answer is in. It counts
 * against its host as dc's own requests do: the spacing of {@code at most n per second|minute}, the units of the
 * host's budgets (by its {@code cost} line, a path's too), a pause a {@code Retry-After} asked for, and a block. A
 * request to the host of the attempt it is made for runs under the place that attempt holds at its host: it takes no
 * place of {@code at most n at once} there, so a page never waits for the place it holds itself. One to another host
 * takes a place there, and gives it back with its answer. No wait is longer than the time given; a request whose
 * start would come later is refused at once.
 * <p>
 * dc implements it with the limits of the run ({@link FetcherContext#admit}); a test gives one of its own.
 */
@FunctionalInterface
public interface RequestAdmission {

    /**
     * Lets every request start at once and counts nothing: a context with no limiter, such as a test's.
     */
    RequestAdmission UNLIMITED = (page, url, method, within) -> AdmittedRequest.COUNTED_NOWHERE;

    /**
     * Waits until a request of the fetcher's own may start, and takes its place.
     *
     * @param page   the attempt dc gave the fetcher that the request is made for
     * @param url    the URL of the request
     * @param method its method
     * @param within the longest it waits
     * @return the request admitted, which gives back what it took when its answer is told or it is closed
     * @throws AdmissionRefusedException when the host blocked dc, a budget of the host is spent, or the request would
     *                                   not start within the time; the request is not sent
     * @throws InterruptedException      when the thread is interrupted while it waits; it took nothing then
     */
    AdmittedRequest admit(FetchRequest page, URI url, String method, Duration within)
            throws AdmissionRefusedException, InterruptedException;
}
