package io.descoped.dc.api.fetch;

import java.util.List;
import java.util.Map;

/**
 * A request of a fetcher's own that dc's host limiter let start ({@link FetcherContext#admit}): it holds what it took
 * at its host until its answer is told ({@link #answered}), its connection is told to have failed ({@link #failed()}),
 * or it is closed without either, as a request given up ({@link #close()}). Whichever comes first gives it back; what
 * comes after does nothing. A fetcher gives back each one it was admitted before its fetch returns, however the fetch
 * ends. The answer counts as an answer to dc's own request does: a {@code 429} or a {@code 503} with
 * {@code Retry-After} pauses the host, the text's {@code busy when} and {@code blocked when status} decide its kind,
 * and the cost lines and the source's word on the budgets ({@code left from header}, {@code renews from header}) are
 * read from it. Its size is no signal: a small script is no block page. dc never tries it again.
 */
public interface AdmittedRequest extends AutoCloseable {

    /**
     * A request that counts nowhere: every answer is taken, and nothing is given back.
     */
    AdmittedRequest COUNTED_NOWHERE = new AdmittedRequest() {
        @Override
        public boolean readsBody() {
            return false;
        }

        @Override
        public boolean answered(int status, Map<String, List<String>> headers, byte[] body) {
            return true;
        }

        @Override
        public void failed() {
            // nothing counts it
        }

        @Override
        public void close() {
            // nothing to give back
        }
    };

    /**
     * Whether the limiter reads the answer's body: a cost line of the request's host reads its items or a number in
     * it. When it does not, the fetcher need not read the body to tell the answer.
     *
     * @return {@code true} when the body is to be given with the answer
     */
    boolean readsBody();

    /**
     * Tells the request's answer, and gives back its place.
     *
     * @param status  its status
     * @param headers its headers, by name, a name in any case
     * @param body    its body, as the fetcher read it, or {@code null} when the fetcher did not read it
     * @return {@code true} when the answer may be given to the page; {@code false} when it is a block (the host blocked
     *         dc, by the text's {@code blocked when status} or a {@code cf-mitigated} header), which the fetcher fails
     *         instead, as dc fails its own request on a block
     */
    boolean answered(int status, Map<String, List<String>> headers, byte[] body);

    /**
     * Tells that the request got no answer because its connection failed or timed out, which the limiter reads as a
     * busy host; and gives back its place.
     */
    void failed();

    /**
     * Gives back its place without telling an answer: the request was given up, or its answer was not seen. What it
     * spent of the host's budgets stays spent.
     */
    @Override
    void close();
}
