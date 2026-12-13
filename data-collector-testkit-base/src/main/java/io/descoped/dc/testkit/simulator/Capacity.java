package io.descoped.dc.testkit.simulator;

import io.descoped.dc.testkit.simulator.ScriptedSource.Answer;
import io.descoped.dc.testkit.simulator.ScriptedSource.Received;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.function.BiFunction;
import java.util.function.Function;

/**
 * A host with a capacity, for the scripted source: it answers slower the more requests are in flight at it, and says
 * so when it is pressed too hard, as a real host does. Its latency is {@code base / (1 - (load - 1) / capacity)}, the
 * load being the requests in flight when one comes, itself included. Above a burst (more requests than {@code burst}
 * come within {@code burstSpan}) it answers a challenge: status 200, an HTML page, and a {@code cf-mitigated} header,
 * or none when it is set to challenge with the page alone. Else above its capacity it answers 503, and above its rate
 * (more requests than {@code rate} within a second) 429 with {@code Retry-After: 1}. Else it answers the content.
 * <p>
 * A host may also meter what it is asked by a quota ({@link #quota(Quota)}), as an API does by points or units: so
 * many units in a window (fixed, from the epoch on the clock of the requests, the time each request came; or rolling), each
 * answered request costing what the quota's cost says of it and its answer. Once the units of the window are spent,
 * it answers 429 with a {@code Retry-After} of the seconds until units come free, or (as some APIs do) 200 with
 * nothing left; a refused request costs nothing. Its answers may say what is left and when units come free
 * ({@value #REMAINING}, and {@value #RESET} in seconds from the answer).
 * <p>
 * {@link #install(ScriptedSource)} gives the source the host's answers and their headers. The host counts what it
 * answered.
 * <p>
 * Stable, as a part of the test kit (docs/developer/testkit.md): from the first SDK release a minor version only adds
 * to it.
 */
public final class Capacity {

    /**
     * The page of a challenge.
     */
    public static final String CHALLENGE = "<!DOCTYPE html><html><head><title>Just a moment...</title></head>"
            + "<body>Checking your browser</body></html>";

    /**
     * The header of what is left of a quota's window after an answer.
     */
    public static final String REMAINING = "X-RateLimit-Remaining";

    /**
     * The header of when units of a quota come free, in whole seconds from the answer.
     */
    public static final String RESET = "X-RateLimit-Reset";

    private static final Duration SECOND = Duration.ofSeconds(1);

    private final int capacity;
    private final Duration base;
    private final int rate;
    private final int burst;
    private final Duration burstSpan;
    private final boolean challengeHeader;
    private final Function<Received, Answer> content;
    private final Quota quota;
    private final Deque<Instant> starts = new ArrayDeque<>();
    private final Map<Received, Map<String, String>> headers = new IdentityHashMap<>();
    // the units the quota counted: by the start of a fixed window, or each spend of a rolling one with its time
    private final Map<Long, Long> fixedSpent = new HashMap<>();
    private final Deque<Map.Entry<Instant, Long>> rollingSpent = new ArrayDeque<>();
    private long unitsSpent;
    private int answered;
    private int busy;
    private int told;
    private int challenged;
    private int throttled;

    private Capacity(int capacity, Duration base, int rate, int burst, Duration burstSpan,
                          boolean challengeHeader, Function<Received, Answer> content, Quota quota) {
        this.capacity = capacity;
        this.base = base;
        this.rate = rate;
        this.burst = burst;
        this.burstSpan = burstSpan;
        this.challengeHeader = challengeHeader;
        this.content = Objects.requireNonNull(content);
        this.quota = quota;
    }

    /**
     * A host that takes {@code capacity} requests at once, answers in {@code base} when it is idle, and takes any
     * rate and any burst.
     *
     * @param capacity the requests it takes at once
     * @param base     its latency when it is idle
     * @param content  the content of an answer
     * @return the host
     */
    public static Capacity of(int capacity, Duration base, Function<Received, Answer> content) {
        return new Capacity(capacity, base, Integer.MAX_VALUE, Integer.MAX_VALUE, Duration.ZERO, true, content,
                null);
    }

    /**
     * The same host, which answers 429 with {@code Retry-After: 1} to more than {@code rate} requests in a second.
     *
     * @param perSecond the rate
     * @return the host
     */
    public Capacity rate(int perSecond) {
        return new Capacity(capacity, base, perSecond, burst, burstSpan, challengeHeader, content, quota);
    }

    /**
     * The same host, which answers a challenge to more than {@code count} requests within {@code span}.
     *
     * @param count  the burst
     * @param span   its time
     * @param header whether the challenge has a {@code cf-mitigated} header, or is the HTML page alone
     * @return the host
     */
    public Capacity burst(int count, Duration span, boolean header) {
        return new Capacity(capacity, base, rate, count, span, header, content, quota);
    }

    /**
     * The same host, which meters what it is asked by a quota.
     *
     * @param quota the quota
     * @return the host
     */
    public Capacity quota(Quota quota) {
        return new Capacity(capacity, base, rate, burst, burstSpan, challengeHeader, content,
                Objects.requireNonNull(quota, "quota"));
    }

    /**
     * Gives a source the answers of the host, and their headers.
     *
     * @param source the source
     */
    public void install(ScriptedSource source) {
        source.script(this::answer);
        source.answerHeaders(this::headers);
    }

    /**
     * The answer to a request.
     *
     * @param request the request
     * @return the answer
     */
    public synchronized Answer answer(Received request) {
        Instant at = request.at();
        starts.addLast(at);
        // the starts are kept as long as the burst's span, or a second for the rate
        Duration kept = burstSpan.compareTo(SECOND) > 0 ? burstSpan : SECOND;
        while (!starts.isEmpty() && Duration.between(starts.peekFirst(), at).compareTo(kept) >= 0) {
            starts.removeFirst();
        }
        long inBurst = starts.stream().filter(start -> Duration.between(start, at).compareTo(burstSpan) < 0).count();
        int load = request.inFlight();
        if (inBurst > burst) {
            challenged++;
            headers.put(request, challengeHeader ? Map.of("cf-mitigated", "challenge") : Map.of());
            return new Answer(200, "text/html; charset=UTF-8", CHALLENGE.getBytes(StandardCharsets.UTF_8),
                    Duration.ZERO);
        }
        if (quota != null && spent(at) >= quota.units()) {
            return spentAnswer(request, at);
        }
        if (load > capacity) {
            busy++;
            return Answer.text(503, "Busy");
        }
        long inSecond = starts.stream().filter(start -> Duration.between(start, at).compareTo(SECOND) < 0).count();
        if (inSecond > rate) {
            told++;
            headers.put(request, Map.of("Retry-After", "1"));
            return Answer.text(429, "Too many requests");
        }
        answered++;
        double share = Math.min(0.95, (load - 1) / (double) capacity);
        Answer answer = content.apply(request).after(Duration.ofNanos((long) (base.toNanos() / (1 - share))));
        if (quota != null) {
            spend(at, quota.cost().apply(request, answer));
            if (quota.headers()) {
                headers.put(request, Map.of(REMAINING, String.valueOf(Math.max(0, quota.units() - spent(at))),
                        RESET, String.valueOf(secondsUntilFree(at))));
            }
        }
        return answer;
    }

    // the answer to a request once the quota's window is spent: it costs nothing
    private Answer spentAnswer(Received request, Instant at) {
        throttled++;
        String seconds = String.valueOf(secondsUntilFree(at));
        if (quota.spentAsOk()) {
            headers.put(request, Map.of(REMAINING, "0", RESET, seconds));
            return Answer.json("{\"errors\": [{\"type\": \"RATE_LIMITED\"}]}");
        }
        headers.put(request, quota.headers() ? Map.of("Retry-After", seconds, REMAINING, "0", RESET, seconds)
                : Map.of("Retry-After", seconds));
        return Answer.text(429, "Quota spent");
    }

    // the units of the quota that count at a time
    private long spent(Instant at) {
        if (quota.fixed()) {
            return fixedSpent.getOrDefault(windowOf(at), 0L);
        }
        while (!rollingSpent.isEmpty() && !rollingSpent.peekFirst().getKey().plus(quota.window()).isAfter(at)) {
            rollingSpent.removeFirst();
        }
        return rollingSpent.stream().mapToLong(Map.Entry::getValue).sum();
    }

    private void spend(Instant at, long cost) {
        unitsSpent += cost;
        if (quota.fixed()) {
            fixedSpent.merge(windowOf(at), cost, Long::sum);
        } else {
            rollingSpent.addLast(Map.entry(at, cost));
        }
    }

    // the start of the fixed window of a time, in milliseconds since the epoch
    private long windowOf(Instant at) {
        long length = quota.window().toMillis();
        return Math.floorDiv(at.toEpochMilli(), length) * length;
    }

    // the whole seconds, at least 1, until units come free: the window's end, or when the oldest spend leaves it
    private long secondsUntilFree(Instant at) {
        Instant free;
        if (quota.fixed()) {
            free = Instant.ofEpochMilli(windowOf(at) + quota.window().toMillis());
        } else {
            free = rollingSpent.isEmpty() ? at : rollingSpent.peekFirst().getKey().plus(quota.window());
        }
        long millis = Math.max(0, Duration.between(at, free).toMillis());
        return Math.max(1, (millis + 999) / 1000);
    }

    /**
     * The headers of the answer to a request, beside its content type.
     *
     * @param request the request
     * @return the headers
     */
    public synchronized Map<String, String> headers(Received request) {
        Map<String, String> given = headers.remove(request);
        return given == null ? Map.of() : given;
    }

    /**
     * The requests answered with content.
     *
     * @return the count
     */
    public synchronized int answered() {
        return answered;
    }

    /**
     * The requests answered 503: above the capacity.
     *
     * @return the count
     */
    public synchronized int busy() {
        return busy;
    }

    /**
     * The requests answered 429: above the rate.
     *
     * @return the count
     */
    public synchronized int told() {
        return told;
    }

    /**
     * The requests answered a challenge: in a burst.
     *
     * @return the count
     */
    public synchronized int challenged() {
        return challenged;
    }

    /**
     * The requests the quota refused: its window was spent.
     *
     * @return the count
     */
    public synchronized int throttled() {
        return throttled;
    }

    /**
     * The units the quota counted, over the host's life.
     *
     * @return the units
     */
    public synchronized long unitsSpent() {
        return unitsSpent;
    }

    /**
     * A quota a host meters what it is asked by.
     *
     * @param units     the units of a window, from 1
     * @param window    the window
     * @param fixed     whether its windows are fixed from the epoch, else rolling
     * @param cost      the units an answered request costs, from the request and its answer
     * @param headers   whether every answer says what is left ({@value #REMAINING}) and when units come free
     *                  ({@value #RESET})
     * @param spentAsOk whether a request past the quota is answered 200 with nothing left, in place of 429
     */
    public record Quota(long units, Duration window, boolean fixed, BiFunction<Received, Answer, Long> cost,
                        boolean headers, boolean spentAsOk) {

        /**
         * Checks the quota.
         *
         * @throws NullPointerException     when the window or the cost is {@code null}
         * @throws IllegalArgumentException when the units are under 1 or the window is not positive
         */
        public Quota {
            Objects.requireNonNull(window, "window");
            Objects.requireNonNull(cost, "cost");
            if (units < 1 || window.isZero() || window.isNegative()) {
                throw new IllegalArgumentException("A quota is 1 unit or more in a positive window");
            }
        }

        /**
         * A quota of requests: each answered request costs 1, and its answers say nothing of it.
         *
         * @param units  the requests of a window
         * @param window the window
         * @param fixed  whether its windows are fixed from the epoch
         * @return the quota
         */
        public static Quota requests(long units, Duration window, boolean fixed) {
            return new Quota(units, window, fixed, (request, answer) -> 1L, false, false);
        }

        /**
         * The same quota, whose answers say what is left and when units come free.
         *
         * @return the quota
         */
        public Quota told() {
            return new Quota(units, window, fixed, cost, true, spentAsOk);
        }

        /**
         * The same quota, with another cost.
         *
         * @param costing the units an answered request costs
         * @return the quota
         */
        public Quota costing(BiFunction<Received, Answer, Long> costing) {
            return new Quota(units, window, fixed, costing, headers, spentAsOk);
        }

        /**
         * The same quota, which answers a request past it 200 with nothing left.
         *
         * @return the quota
         */
        public Quota answeredOkWhenSpent() {
            return new Quota(units, window, fixed, cost, headers, true);
        }
    }
}
