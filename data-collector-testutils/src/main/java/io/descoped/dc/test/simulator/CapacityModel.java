package io.descoped.dc.test.simulator;

import io.descoped.dc.test.simulator.ScriptedSource.Answer;
import io.descoped.dc.test.simulator.ScriptedSource.Received;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;

/**
 * A host with a capacity, for the scripted source: it answers slower the more requests are in flight at it, and says
 * so when it is pressed too hard, as a real host does. Its latency is {@code base / (1 - (load - 1) / capacity)}, the
 * load being the requests in flight when one comes, itself included. Above a burst (more requests than {@code burst}
 * come within {@code burstSpan}) it answers a challenge: status 200, an HTML page, and a {@code cf-mitigated} header,
 * or none when it is set to challenge with the page alone. Else above its capacity it answers 503, and above its rate
 * (more requests than {@code rate} within a second) 429 with {@code Retry-After: 1}. Else it answers the content.
 * <p>
 * {@link #install(ScriptedSource)} gives the source the model's answers and their headers. The model counts what it
 * answered.
 */
public final class CapacityModel {

    /**
     * The page of a challenge.
     */
    public static final String CHALLENGE = "<!DOCTYPE html><html><head><title>Just a moment...</title></head>"
            + "<body>Checking your browser</body></html>";

    private static final Duration SECOND = Duration.ofSeconds(1);

    private final int capacity;
    private final Duration base;
    private final int rate;
    private final int burst;
    private final Duration burstSpan;
    private final boolean challengeHeader;
    private final Function<Received, Answer> content;
    private final Deque<Instant> starts = new ArrayDeque<>();
    private final Map<Received, Map<String, String>> headers = new IdentityHashMap<>();
    private int answered;
    private int busy;
    private int told;
    private int challenged;

    private CapacityModel(int capacity, Duration base, int rate, int burst, Duration burstSpan,
                          boolean challengeHeader, Function<Received, Answer> content) {
        this.capacity = capacity;
        this.base = base;
        this.rate = rate;
        this.burst = burst;
        this.burstSpan = burstSpan;
        this.challengeHeader = challengeHeader;
        this.content = Objects.requireNonNull(content);
    }

    /**
     * A host that takes {@code capacity} requests at once, answers in {@code base} when it is idle, and takes any
     * rate and any burst.
     *
     * @param capacity the requests it takes at once
     * @param base     its latency when it is idle
     * @param content  the content of an answer
     * @return the model
     */
    public static CapacityModel of(int capacity, Duration base, Function<Received, Answer> content) {
        return new CapacityModel(capacity, base, Integer.MAX_VALUE, Integer.MAX_VALUE, Duration.ZERO, true, content);
    }

    /**
     * The same host, which answers 429 with {@code Retry-After: 1} to more than {@code rate} requests in a second.
     *
     * @param perSecond the rate
     * @return the model
     */
    public CapacityModel rate(int perSecond) {
        return new CapacityModel(capacity, base, perSecond, burst, burstSpan, challengeHeader, content);
    }

    /**
     * The same host, which answers a challenge to more than {@code count} requests within {@code span}.
     *
     * @param count  the burst
     * @param span   its time
     * @param header whether the challenge has a {@code cf-mitigated} header, or is the HTML page alone
     * @return the model
     */
    public CapacityModel burst(int count, Duration span, boolean header) {
        return new CapacityModel(capacity, base, rate, count, span, header, content);
    }

    /**
     * Gives a source the answers of the model, and their headers.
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
        while (!starts.isEmpty() && Duration.between(starts.peekFirst(), at).compareTo(SECOND) >= 0) {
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
        if (load > capacity) {
            busy++;
            return Answer.text(503, "Busy");
        }
        if (starts.size() > rate) {
            told++;
            headers.put(request, Map.of("Retry-After", "1"));
            return Answer.text(429, "Too many requests");
        }
        answered++;
        double share = Math.min(0.95, (load - 1) / (double) capacity);
        return content.apply(request).after(Duration.ofNanos((long) (base.toNanos() / (1 - share))));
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
}
