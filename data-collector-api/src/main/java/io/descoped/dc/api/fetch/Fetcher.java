package io.descoped.dc.api.fetch;

import java.io.IOException;

/**
 * A fetcher of one run, which its {@link FetcherProvider} opened: it is given each attempt of each request of the run
 * that names it, and gives back what it fetched. dc keeps everything around the fetch: which requests are made and in
 * which order, their headers and where they go, the limits of the source, the waits and the attempts, and what is
 * stored. A fetcher never writes the stream.
 * <p>
 * The items of a run fetch at the same time, so {@link #fetch} is called from several threads at once. dc cancels an
 * attempt that takes longer than {@link FetcherContext#timeout()} by interrupting the thread of {@link #fetch}: a
 * fetcher stops then, and throws. dc closes the fetcher when the run ends, whatever the end.
 */
public interface Fetcher extends AutoCloseable {

    /**
     * Fetches one attempt of a request. The headers of the request ({@link FetchRequest#headers()}) go only to the
     * origin of its URL: a fetcher never sends them with a request of its own for a sub-resource to another origin. A
     * fetcher follows no redirect: it gives a redirect as what it fetched, its status and its {@code Location}, and dc
     * follows it, one hop at a time, with the same fetcher, under its host limiter, the origins of the credentials and
     * its guard against addresses it must not reach.
     *
     * @param request the attempt
     * @return what was fetched
     * @throws IOException          when the fetch fails; the attempt counts as failed, and dc tries it again when
     *                              attempts are left
     * @throws InterruptedException when the thread is interrupted: the run stops, or the attempt took too long
     */
    Fetched fetch(FetchRequest request) throws IOException, InterruptedException;

    /**
     * Opens a browser session for a journey, at its URL, when the provider offers sessions
     * ({@link FetcherProvider#sessions()}): one for each journey of the run, which dc closes when the journey ends,
     * whatever the end. A session is used once and by one journey. A fetcher that offers none is never asked: dc
     * refuses a journey through it before the run.
     *
     * @param request the URL and the options
     * @return the session, at the page of the URL
     * @throws IOException                   when the session cannot be opened
     * @throws InterruptedException          when the thread is interrupted
     * @throws UnsupportedOperationException by default: the fetcher offers no sessions
     */
    default Session session(SessionRequest request) throws IOException, InterruptedException {
        throw new UnsupportedOperationException("the fetcher offers no browser sessions");
    }

    /**
     * Closes the fetcher and what it holds; it is not called again. Nothing by default.
     */
    @Override
    default void close() {
        // a fetcher that holds nothing has nothing to close
    }
}
