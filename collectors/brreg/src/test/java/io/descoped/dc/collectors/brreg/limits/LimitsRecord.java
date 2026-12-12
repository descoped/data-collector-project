package io.descoped.dc.collectors.brreg.limits;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.descoped.dc.api.observer.EngineObserver;
import io.descoped.dc.api.observer.HostEvent;
import io.descoped.dc.api.observer.LimitWindow;
import io.descoped.dc.api.observer.RequestEvent;
import io.descoped.dc.api.observer.RequestObservation;

import java.io.BufferedWriter;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import java.util.regex.Pattern;

/**
 * Every decision of the host limiter for one worker, written as JSON lines to {@code <dir>/<host>.jsonl}, one file
 * per host, written anew by each run: the windows that ended (the limit, the window's answers, its p50 and p90
 * latency, the baseline it was judged against, the limit and spacing after), the changes of the limit, the pauses,
 * the blocks and the retries the budget refused. Numbers, the host and the limiter's own words only: never a URL, a
 * header or a body. Times are in milliseconds; a latency the window did not measure is {@code null}.
 * <p>
 * The engine calls an observer on the run's threads: a line is written and flushed under one lock, which is short.
 * What the test asserts it reads from the lists kept beside the file, and from the requests in flight: each request
 * the engine sent while the record is heard ({@link LimitsObserver}), until it is answered or fails.
 */
final class LimitsRecord implements EngineObserver, AutoCloseable {

    // a host's name as dc keeps it, lower case: the only names that become a file name
    private static final Pattern HOST = Pattern.compile("[a-z0-9][a-z0-9.-]{0,252}");

    private final UUID workerId;
    private final Path dir;
    private final ObjectMapper mapper = new ObjectMapper();
    private final Map<String, BufferedWriter> files = new HashMap<>();

    final List<LimitWindow> windows = Collections.synchronizedList(new ArrayList<>());
    final List<Integer> limits = Collections.synchronizedList(new ArrayList<>());
    final List<String> blocks = Collections.synchronizedList(new ArrayList<>());
    final List<String> pauses = Collections.synchronizedList(new ArrayList<>());
    // the requests sent and not yet answered or failed
    final AtomicInteger inFlight = new AtomicInteger();

    /**
     * A record of one worker's limiter.
     *
     * @param workerId the worker
     * @param dir      the directory of the files
     */
    LimitsRecord(UUID workerId, Path dir) {
        this.workerId = workerId;
        this.dir = dir;
    }

    @Override
    public void limitWindowEnded(HostEvent host, LimitWindow window) {
        if (mine(host)) {
            windows.add(window);
            write(host.host(), "window", line -> line
                    .put("limit", window.limit())
                    .put("next", window.next())
                    .put("answers", window.answers())
                    .put("inUse", window.inUse())
                    .put("p50Ms", millis(window.p50()))
                    .put("p90Ms", millis(window.p90()))
                    .put("baselineMs", millis(window.baseline()))
                    .put("latency", window.latency().name())
                    .put("measuring", window.measuring())
                    .put("lastedMs", millis(window.lasted()))
                    .put("spacingMs", millis(window.spacing())));
        }
    }

    @Override
    public RequestObservation requestStarted(RequestEvent request) {
        inFlight.incrementAndGet();
        AtomicBoolean ended = new AtomicBoolean();
        return new RequestObservation() {
            @Override
            public void close() {
                if (ended.compareAndSet(false, true)) {
                    inFlight.decrementAndGet();
                }
            }
        };
    }

    @Override
    public void limitChanged(HostEvent host, int from, int to, String why) {
        if (mine(host)) {
            limits.add(to);
            write(host.host(), "limit", line -> line.put("from", from).put("to", to).put("why", why));
        }
    }

    @Override
    public void hostPaused(HostEvent host, Instant until, String why) {
        if (mine(host)) {
            pauses.add(why);
            write(host.host(), "pause", line -> line
                    .put("forMs", Math.max(0, Duration.between(Instant.now(), until).toMillis()))
                    .put("why", why));
        }
    }

    @Override
    public void hostBlocked(HostEvent host, String why, boolean last) {
        if (mine(host)) {
            blocks.add(why);
            write(host.host(), "block", line -> line.put("why", why).put("last", last));
        }
    }

    @Override
    public void retryRefused(HostEvent host) {
        if (mine(host)) {
            write(host.host(), "retry-refused", _ -> {
            });
        }
    }

    /**
     * Writes the last line of a host's record: how the run ended and how long it ran.
     *
     * @param host   the host
     * @param status how the run ended
     * @param ran    how long it ran
     */
    void ended(String host, String status, Duration ran) {
        write(host, "end", line -> line.put("status", status).put("ranMs", ran.toMillis())
                .put("windows", windows.size()));
    }

    private boolean mine(HostEvent host) {
        return workerId.equals(host.workerId());
    }

    private static Long millis(Duration duration) {
        return duration == null ? null : duration.toMillis();
    }

    private synchronized void write(String host, String event, Consumer<ObjectNode> fields) {
        if (host == null || !HOST.matcher(host).matches()) {
            return;
        }
        ObjectNode line = mapper.createObjectNode().put("at", Instant.now().toString()).put("event", event)
                .put("host", host);
        fields.accept(line);
        try {
            BufferedWriter out = files.get(host);
            if (out == null) {
                Files.createDirectories(dir);
                out = Files.newBufferedWriter(dir.resolve(host + ".jsonl"), StandardCharsets.UTF_8,
                        StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING, StandardOpenOption.WRITE);
                files.put(host, out);
            }
            out.write(mapper.writeValueAsString(line));
            out.newLine();
            out.flush();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    @Override
    public synchronized void close() throws IOException {
        for (BufferedWriter out : files.values()) {
            out.close();
        }
        files.clear();
    }
}
