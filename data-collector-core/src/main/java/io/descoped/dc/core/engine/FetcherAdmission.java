package io.descoped.dc.core.engine;

import io.descoped.dc.api.fetch.AdmissionRefusedException;
import io.descoped.dc.api.fetch.AdmittedRequest;
import io.descoped.dc.api.fetch.FetchRequest;
import io.descoped.dc.api.fetch.RequestAdmission;
import io.descoped.dc.api.model.api.Cost;
import io.descoped.dc.core.document.DocumentKind;
import io.descoped.dc.core.limits.Answer;
import io.descoped.dc.core.limits.HostBlockedException;
import io.descoped.dc.core.limits.HostBudgetSpentException;
import io.descoped.dc.core.limits.Outcome;
import io.descoped.dc.core.limits.Outcomes;
import io.descoped.dc.core.limits.RunLimits;
import io.descoped.dc.core.limits.Signals;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.net.URI;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.OptionalInt;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Supplier;

/**
 * The host limiter of a run, as a fetcher meets it for the requests it makes of its own ({@link RequestAdmission}):
 * each takes its place through the run's {@link RunLimits#enterOwn}, under the place of the attempt it is made for at
 * that attempt's host, and its answer is read as the answer to an attempt of dc's own is: its kind ({@link Outcomes},
 * with the run's signals of the host but its size, as a login's is read: a small script is no block page, and its
 * {@code Accept} is the page's, no word of the text), what its cost line reads of a 2xx answer, and the source's word
 * on the budgets. Reading a cost never fails anything.
 */
final class FetcherAdmission implements RequestAdmission {

    private static final Logger LOG = LoggerFactory.getLogger(FetcherAdmission.class);

    private final Supplier<RunLimits> limits;
    private final QueryRunner queries;

    /**
     * The admission of a run.
     *
     * @param limits  the limits of the run, as they are when a request asks
     * @param queries the queries of the run, with which a cost line reads an answer
     */
    FetcherAdmission(Supplier<RunLimits> limits, QueryRunner queries) {
        this.limits = limits;
        this.queries = queries;
    }

    @Override
    public AdmittedRequest admit(FetchRequest page, URI url, String method, Duration within)
            throws AdmissionRefusedException, InterruptedException {
        String host = RunLimits.host(url.toString());
        RunLimits.Pass pass;
        try {
            pass = limits.get().enterOwn(url.toString(), method, page.url().toString(), within);
        } catch (HostBudgetSpentException _) {
            throw new AdmissionRefusedException(AdmissionRefusedException.Reason.BUDGET_SPENT, "A budget of the host "
                    + host + " is spent");
        } catch (HostBlockedException _) {
            throw new AdmissionRefusedException(AdmissionRefusedException.Reason.BLOCKED, "The host " + host
                    + " blocked dc");
        } catch (IllegalStateException _) {
            // the run left its hosts: a wait the fetcher did not stop in time asks after its fetch, and is let go
            throw new AdmissionRefusedException(AdmissionRefusedException.Reason.LATE, "A request to the host " + host
                    + " is not let start: the run has ended");
        }
        if (pass == null) {
            throw new AdmissionRefusedException(AdmissionRefusedException.Reason.LATE, "A request to the host " + host
                    + " would not start within the time of the attempt");
        }
        return new Admitted(pass, limits.get().signals(url.toString()).ofALogin());
    }

    // a request admitted: its pass given back once, with its answer, its failure, or nothing
    private final class Admitted implements AdmittedRequest {

        private final RunLimits.Pass pass;
        private final Signals signals;
        private final AtomicBoolean done = new AtomicBoolean();

        Admitted(RunLimits.Pass pass, Signals signals) {
            this.pass = pass;
            this.signals = signals;
        }

        @Override
        public boolean readsBody() {
            return BudgetReading.readsBody(pass.cost());
        }

        @Override
        public boolean answered(int status, Map<String, List<String>> headers, byte[] body) {
            if (!done.compareAndSet(false, true)) {
                return true;
            }
            try (pass) {
                byte[] read = body == null ? new byte[0] : body;
                String type = contentType(headers);
                Answer answer = Outcomes.of(OptionalInt.of(status), headers, type, read, read.length, List.of(),
                        false, signals, Instant.now());
                pass.answered(answer);
                read(status, headers, type, body);
                return answer.outcome() != Outcome.BLOCKED;
            }
        }

        // what the answer says of its host's budgets: what its cost line reads of a 2xx answer, and the source's word
        private void read(int status, Map<String, List<String>> headers, String type, byte[] body) {
            Cost line = pass.cost();
            boolean reads = line != null && line.reading() != null && (body != null || !readsBody());
            if (!reads && pass.budgets().isEmpty()) {
                return;
            }
            long added = 0;
            if (reads && status >= 200 && status < 300) {
                try {
                    added = BudgetReading.added(line, headers, () -> Doc.response(body,
                            DocumentKind.of(type, body)), queries);
                } catch (RuntimeException e) {
                    LOG.debug("The cost of an answer to a fetcher's own request could not be read ({}): it adds"
                            + " nothing", e.getClass().getSimpleName());
                }
            }
            pass.read(added, BudgetReading.words(pass, headers));
        }

        @Override
        public void failed() {
            if (done.compareAndSet(false, true)) {
                try (pass) {
                    pass.answered(Answer.of(Outcome.BUSY, "a timeout or a failed connection"));
                }
            }
        }

        @Override
        public void close() {
            if (done.compareAndSet(false, true)) {
                pass.close();
            }
        }
    }

    // the content type of an answer, whatever the case of its name
    private static String contentType(Map<String, List<String>> headers) {
        return headers.entrySet().stream().filter(header -> "content-type".equalsIgnoreCase(header.getKey()))
                .flatMap(header -> header.getValue().stream()).findFirst().orElse(null);
    }
}
