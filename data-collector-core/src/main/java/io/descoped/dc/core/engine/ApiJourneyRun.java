package io.descoped.dc.core.engine;

import io.descoped.dc.api.error.ExecutionException;
import io.descoped.dc.api.model.Function;
import io.descoped.dc.api.model.api.Method;
import io.descoped.dc.api.model.api.Next;
import io.descoped.dc.api.model.api.Request;
import io.descoped.dc.api.model.api.Retry;
import io.descoped.dc.api.model.journey.AnswerWait;
import io.descoped.dc.api.model.journey.ByRequests;
import io.descoped.dc.api.model.journey.Journey;
import io.descoped.dc.api.model.journey.JourneyRequest;

import java.time.Duration;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * The run of a journey by requests, the start of its specification: its requests one at a time, in order, on the
 * run's thread, then the answer to the last, which the journey's steps read as a function's response
 * ({@code Functions}), beside the values its requests read.
 * <p>
 * Each request is sent as a request function's ({@link RequestSender#sendForJourney}): every attempt passes the limiter
 * of its host, the address guard and the redirects, with the credentials bound to its origin, the login it names and
 * the most of a body. It sees the specification's parameters and the {@code next} values of the requests before it;
 * its own {@code next} lines read its answer, and what they read is a value of the journey, which every later request
 * and the journey's steps see. A request with a {@code wait for} is sent again, every so often, until its answer
 * matches the wait (compared as a feed's {@code stop when} compares, {@link Stops}); an answer that does not match
 * when the next attempt would start past the wait's bound fails the run ({@value #TIMEOUT}), and so does a
 * status its {@code accept} lines do not take. The {@code next} lines of such a request read the answer that matched.
 * <p>
 * Nothing of a browser holds: there is none, no origin the operator lists and no encryption is asked for. The run
 * writes nothing to the stream; what its steps store is written by them, as a request function's steps write.
 */
final class ApiJourneyRun implements StartRun {

    /**
     * The code of a wait whose answer did not match within its bound, as the code of a step of a journey in a browser
     * that did not end within its deadline.
     */
    static final String TIMEOUT = "journey.timeout";

    private final Journey journey;
    private final List<JourneyRequest> requests;
    private final List<String> accepts;
    private final QueryRunner queries;
    private final Map<String, Object> parameters;
    private final RunControl control;
    private final Map<String, Object> values = new LinkedHashMap<>();

    private ApiJourneyRun(Journey journey, List<JourneyRequest> requests, List<String> accepts, QueryRunner queries,
                          Map<String, Object> parameters, RunControl control) {
        this.journey = journey;
        this.requests = requests;
        this.accepts = accepts;
        this.queries = queries;
        this.parameters = parameters;
        this.control = control;
    }

    /**
     * The run of a journey by requests.
     *
     * @param journey    the journey, by requests
     * @param accepts    the {@code Accept} of each of its requests, in order, that dc sends when the text sets none
     * @param queries    the run's queries
     * @param parameters the values of the specification's parameters
     * @param control    the run's control
     * @return the run
     */
    static ApiJourneyRun of(Journey journey, List<String> accepts, QueryRunner queries,
                                   Map<String, Object> parameters, RunControl control) {
        if (!(journey.walk() instanceof ByRequests(var requests))) {
            throw new IllegalArgumentException("The journey " + journey.id() + " walks in a browser");
        }
        if (accepts.size() != requests.size()) {
            throw new IllegalArgumentException("An Accept for each request of the journey " + journey.id());
        }
        return new ApiJourneyRun(journey, requests, List.copyOf(accepts), queries, parameters,
                Objects.requireNonNull(control, "control"));
    }

    /**
     * Whether this is the run of a journey.
     *
     * @param function the journey
     * @return {@code true} when it is this run's
     */
    @Override
    public boolean isOf(Function function) {
        return journey.equals(function);
    }

    /**
     * Sends the journey's requests in order, each read before the next is sent.
     *
     * @param sender what sends the requests
     * @return the answer to the last request, which the journey's steps read
     * @throws InterruptedException when the thread is interrupted while a wait waits
     */
    @Override
    public Fetched run(RequestSender sender) throws InterruptedException {
        Map<String, Object> variables = new LinkedHashMap<>(parameters);
        Fetched last = null;
        for (int i = 0; i < requests.size(); i++) {
            control.check();
            JourneyRequest request = requests.get(i);
            Request function = request.asRequest(journey.id());
            Retry retry = request.method() == Method.GET ? request.retry() : null;
            Fetched fetched = request.until() == null
                    ? sender.sendForJourney(function, accepts.get(i), variables, retry)
                    : waitFor(sender, function, i, request.until(), variables, retry);
            Doc document = fetched.document();
            for (Next next : request.next()) {
                Object value = queries.next(next, "the journey '" + journey.id() + "'", document, document,
                        variables);
                variables.put(next.name(), value);
                values.put(next.name(), value);
            }
            last = fetched;
        }
        return last;
    }

    /**
     * The values the journey's requests read, by name, once it has run.
     *
     * @return the values
     */
    @Override
    public Map<String, Object> values() {
        return Collections.unmodifiableMap(values);
    }

    // a request sent again every so often until its answer matches its wait, within the wait's bound: an attempt that
    // would start past it is not sent
    private Fetched waitFor(RequestSender sender, Request function, int index, AnswerWait until,
                            Map<String, Object> variables, Retry retry) throws InterruptedException {
        String what = "The wait of the request " + (index + 1) + " of the journey '" + journey.id() + "'";
        long started = System.nanoTime();
        while (true) {
            Fetched fetched = sender.sendForJourney(function, accepts.get(index), variables, retry);
            Doc document = fetched.document();
            Object left = queries.value(until.left(), document, document, variables);
            Object right = queries.value(until.right(), document, document, variables);
            if (Stops.compare(what, left, until.comparison(), right)) {
                return fetched;
            }
            Duration waited = Duration.ofNanos(System.nanoTime() - started);
            if (waited.plus(until.every()).compareTo(until.upTo()) > 0) {
                throw new ExecutionException(TIMEOUT + ": The answer to the request " + (index + 1)
                        + " of the journey " + journey.id() + " did not match its wait within its " + until.upTo());
            }
            Thread.sleep(until.every());
            control.check();
        }
    }
}
