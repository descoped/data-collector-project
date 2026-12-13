package io.descoped.dc.core.health;

import com.fasterxml.jackson.annotation.JsonAnyGetter;
import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonPropertyOrder;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.descoped.dc.api.content.HealthContentStreamMonitor;
import io.descoped.dc.api.health.HealthResourceUtils;
import io.descoped.dc.api.observer.ContentEvent;
import io.descoped.dc.api.observer.EngineObserver;
import io.descoped.dc.api.observer.FunctionEvent;
import io.descoped.dc.api.observer.Observation;
import io.descoped.dc.api.observer.PositionEvent;
import io.descoped.dc.api.observer.RunEvent;
import io.descoped.dc.api.observer.WorkerEvent;
import io.descoped.dc.core.engine.TopicState;
import io.descoped.dc.core.executor.WorkerStatus;
import io.descoped.dc.core.util.CommonUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.math.RoundingMode;
import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.LongConsumer;

/**
 * The health state of one worker: an engine observer that hears the events of that worker only, known by its id,
 * and keeps what they tell. {@link #build()} takes a snapshot of it as a {@link WorkerInfo}. The content stream
 * section counts the run's own writes, the content events of its topic and its page topic, which no other run writes
 * while it runs: the store's own monitor counts every run of the store since it was opened, and only tells whether
 * the store is up.
 * <p>
 * The events come on the worker's thread and on its pool's. Each value is an atomic reference or counter of its own,
 * written by one event and read by a snapshot on another thread, such as one of {@code /health}; a snapshot is not
 * taken at one instant of the run. After a run that failed or was cancelled, tasks of the pool that are still at
 * work send their events after the run's end, so the counts can still rise while the status already says how the run
 * ended: they count work that was done.
 */
public class HealthWorkerMonitor implements EngineObserver {

    private static final ObjectMapper JSON = new ObjectMapper();

    private static final Logger LOG = LoggerFactory.getLogger(HealthWorkerMonitor.class);

    private final UUID workerId;
    private final HealthContentStreamMonitor contentStreamMonitor;

    final AtomicReference<RunEvent> runRef = new AtomicReference<>();
    final AtomicReference<WorkerStatus> statusRef = new AtomicReference<>();
    final AtomicLong startedRef = new AtomicLong(0);
    final AtomicLong endedRef = new AtomicLong(0);
    final AtomicReference<String> failureCauseRef = new AtomicReference<>();
    final AtomicReference<ObjectNode> threadDumpRef = new AtomicReference<>();

    final AtomicLong completedRequestCountRef = new AtomicLong(0);
    final AtomicLong lastRequestDurationMilliSecondsRef = new AtomicLong(0);
    final AtomicLong requestDurationMilliSecondsRef = new AtomicLong(0);
    final AtomicLong requestRetryOnFailureCountRef = new AtomicLong(0);
    final AtomicInteger prefetchThresholdRef = new AtomicInteger(0);
    final AtomicLong prefetchCountRef = new AtomicLong(0);
    final AtomicLong totalExpectedCountRef = new AtomicLong(0);
    final AtomicLong totalCompletedCountRef = new AtomicLong(0);

    final AtomicReference<String> startPositionRef = new AtomicReference<>();
    final AtomicReference<String> lastPositionRef = new AtomicReference<>();
    final AtomicReference<HealthContentStreamMonitor> contentStreamMonitorRef = new AtomicReference<>();
    // the run's own writes; the active counts are the store's, which the run's section does not show
    private final HealthContentStreamMonitor runContent = new HealthContentStreamMonitor(this::storeClosed,
            () -> null, () -> null);

    /**
     * Creates the monitor of a worker.
     *
     * @param workerId             the worker's id: the monitor hears the events of this worker only
     * @param contentStreamMonitor the monitor of the content store the worker writes to, or {@code null}
     */
    public HealthWorkerMonitor(UUID workerId, HealthContentStreamMonitor contentStreamMonitor) {
        this.workerId = workerId;
        this.contentStreamMonitor = contentStreamMonitor;
    }

    /**
     * The worker's status.
     *
     * @return the status, or {@code null} before the run started
     */
    public WorkerStatus status() {
        return statusRef.get();
    }

    // the content store's monitor, once the run started
    HealthContentStreamMonitor contentStreamMonitor() {
        return contentStreamMonitorRef.get();
    }

    private boolean mine(UUID id) {
        return workerId.equals(id);
    }

    // a write to the run's topic or its page topic, once the run started
    private boolean mine(ContentEvent content) {
        RunEvent run = runRef.get();
        return run != null && run.topic() != null && content != null
                && (run.topic().equals(content.topic()) || TopicState.pageTopic(run.topic()).equals(content.topic()));
    }

    private boolean storeClosed() {
        return contentStreamMonitor != null && !contentStreamMonitor.isUp();
    }

    @Override
    public void runStarted(RunEvent run) {
        if (!mine(run.worker().workerId())) {
            return;
        }
        runRef.set(run);
        contentStreamMonitorRef.set(contentStreamMonitor);
        statusRef.set(WorkerStatus.RUNNING);
        startedRef.set(run.started().toEpochMilli());
    }

    @Override
    public void runEnded(WorkerEvent worker, String status, Instant ended, Throwable failure) {
        if (!mine(worker.workerId())) {
            return;
        }
        WorkerStatus workerStatus = WorkerStatus.valueOf(status);
        statusRef.set(workerStatus);
        endedRef.set(ended.toEpochMilli());
        if (workerStatus == WorkerStatus.FAILED) {
            // taken on the worker's thread, before its pool is shut down, so it shows what the pool was doing
            try {
                ObjectNode threadDump = JSON.convertValue(new HealthThreadsResource().resource(), ObjectNode.class);
                threadDumpRef.set(threadDump);
                failureCauseRef.set(CommonUtils.captureStackTrace(failure));
            } catch (RuntimeException e) {
                LOG.error("Error occurred during serialization of HealthThreadsResource!\n{}", CommonUtils.captureStackTrace(e));
            }
        }
    }

    @Override
    public void attemptFailed(FunctionEvent operation, int attempt) {
        if (mine(operation.workerId())) {
            requestRetryOnFailureCountRef.incrementAndGet();
        }
    }

    @Override
    public void requestCompleted(FunctionEvent operation, Duration duration) {
        if (!mine(operation.workerId())) {
            return;
        }
        completedRequestCountRef.incrementAndGet();
        lastRequestDurationMilliSecondsRef.set(duration.toMillis());
        requestDurationMilliSecondsRef.addAndGet(duration.toMillis());
    }

    @Override
    public void feedStarted(FunctionEvent feed, int readAhead) {
        if (mine(feed.workerId())) {
            prefetchThresholdRef.set(readAhead);
        }
    }

    @Override
    public void pageStarted(FunctionEvent feed) {
        if (mine(feed.workerId())) {
            prefetchCountRef.incrementAndGet();
        }
    }

    @Override
    public void pageEntriesCompleted(FunctionEvent feed) {
        if (mine(feed.workerId())) {
            prefetchCountRef.decrementAndGet();
        }
    }

    @Override
    public void positionsExpected(FunctionEvent feed, int count) {
        if (mine(feed.workerId())) {
            totalExpectedCountRef.addAndGet(count);
        }
    }

    @Override
    public void positionsCompleted(FunctionEvent feed, int count) {
        if (mine(feed.workerId())) {
            totalCompletedCountRef.addAndGet(count);
        }
    }

    @Override
    public Observation addingPage(ContentEvent content) {
        if (!mine(content)) {
            return Observation.NONE;
        }
        return new Written(() -> {
            runContent.incrementPaginationDocumentCount();
            runContent.addPaginationDocumentSize(content.bytes());
        }, runContent::updateLastPaginationDocumentWriteDuration);
    }

    @Override
    public void entryBuffered(ContentEvent content) {
        if (mine(content)) {
            runContent.incrementEntryBufferCount();
            runContent.addEntryBufferSize(content.bytes());
        }
    }

    @Override
    public void documentBuffered(ContentEvent content) {
        if (mine(content)) {
            runContent.incrementDocumentBufferCount();
            runContent.addDocumentBufferSize(content.bytes());
        }
    }

    @Override
    public Observation publishing(ContentEvent content, int positions) {
        if (!mine(content)) {
            return Observation.NONE;
        }
        return new Written(() -> {
            runContent.addPublishedPositionCount(positions);
            runContent.updateLastSeen();
        }, runContent::updateLastPublishedPositionWriteDuration);
    }

    // a write of the run, counted once it is done, with how long it took; a write that failed is not counted
    private static final class Written implements Observation {

        private final Runnable done;
        private final LongConsumer took;
        private final long started = System.nanoTime();
        private volatile boolean failed;

        Written(Runnable done, LongConsumer took) {
            this.done = done;
            this.took = took;
        }

        @Override
        public void failed(Throwable failure) {
            failed = true;
        }

        @Override
        public void close() {
            if (!failed) {
                done.run();
                took.accept(Duration.ofNanos(System.nanoTime() - started).toMillis());
            }
        }
    }

    @Override
    public void positionsReleased(PositionEvent first, PositionEvent last) {
        if (!mine(first.workerId())) {
            return;
        }
        // the first position the run released is its start position
        startPositionRef.compareAndSet(null, first.position());
        lastPositionRef.set(last.position());
    }

    /**
     * Takes a snapshot of the worker's health. Before the run started, it has no specification, no settings and no
     * content stream part.
     *
     * @return the snapshot
     */
    public WorkerInfo build() {
        RunEvent run = runRef.get();
        RunEvent.Settings settings = run == null ? null : run.settings();
        long started = startedRef.get();
        long ended = endedRef.get();
        return new WorkerInfo(
                statusRef.get(),
                run == null ? null : run.worker().specificationId(),
                run == null ? null : run.worker().name(),
                started == 0L ? null : Instant.ofEpochMilli(started).toString(),
                ended == 0L ? null : Instant.ofEpochMilli(ended).toString(),
                started == 0L ? null : HealthResourceUtils.durationAsString(started),
                run == null ? null : run.start().kind(),
                run == null ? null : run.start().function(),
                failureCauseRef.get(),
                new SecurityInfo(settings == null ? null : settings.sslBundleName()),
                requestInfo(settings, started),
                contentStoreInfo(run),
                threadPoolInfo(settings),
                threadDumpRef.get());
    }

    private RequestInfo requestInfo(RunEvent.Settings settings, long started) {
        long now = System.currentTimeMillis();
        Float averageRequestPerSecond = HealthResourceUtils.divide(completedRequestCountRef.get(), (now - started) / 1000);
        DecimalFormat df = new DecimalFormat("#.##", DecimalFormatSymbols.getInstance(Locale.ROOT));
        df.setRoundingMode(RoundingMode.UP);
        averageRequestPerSecond = Float.parseFloat(df.format(averageRequestPerSecond));

        float averageRequestDurationMillis = HealthResourceUtils.divide(requestDurationMilliSecondsRef.get(), completedRequestCountRef.get());

        return new RequestInfo(
                settings == null ? null : settings.connectTimeout().toString(),
                settings == null ? null : settings.requestTimeout().toString(),
                settings == null ? Map.of() : settings.headers(),
                completedRequestCountRef.get(),
                averageRequestPerSecond,
                lastRequestDurationMilliSecondsRef.get(),
                Math.round(averageRequestDurationMillis),
                requestRetryOnFailureCountRef.get(),
                prefetchThresholdRef.get(),
                prefetchCountRef.get(),
                totalExpectedCountRef.get(),
                totalCompletedCountRef.get()
        );
    }

    private ContentStoreInfo contentStoreInfo(RunEvent run) {
        // a snapshot taken before the run started has no content stream part
        HealthContentStreamMonitor streamMonitor = contentStreamMonitorRef.get();
        return new ContentStoreInfo(
                run == null ? null : run.topic(),
                startPositionRef.get(),
                lastPositionRef.get(),
                streamMonitor == null ? null : runContent.build()
        );
    }

    private static Map<String, Object> threadPoolInfo(RunEvent.Settings settings) {
        Map<String, Object> threadPoolInfo = new LinkedHashMap<>();
        if (settings != null) {
            threadPoolInfo.put("core-pool-size", settings.corePoolSize());
            threadPoolInfo.put("maximum-pool-size", settings.maximumPoolSize());
        }
        return threadPoolInfo;
    }

    /**
     * A snapshot of a worker's health.
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    @SuppressWarnings("WeakerAccess")
    public static class WorkerInfo {
        /**
         * The worker's status; not rendered.
         */
        @JsonIgnore
        public final WorkerStatus status;
        /**
         * The specification's id.
         */
        @JsonProperty("specificationId")
        public final String specificationId;
        /**
         * The specification's name.
         */
        @JsonProperty("name")
        public final String name;
        /**
         * The time the worker started, or {@code null}.
         */
        @JsonProperty("started")
        public final String started;
        /**
         * The time the worker ended, or {@code null}.
         */
        @JsonProperty("ended")
        public final String ended;
        /**
         * The time since the worker started, or {@code null} when it has not started.
         */
        @JsonProperty("duration")
        public final String duration;
        /**
         * The type of the start node.
         */
        @JsonProperty("start-function")
        public final String startFunction;
        /**
         * The id of the start node.
         */
        @JsonProperty("start-function-id")
        public final String startFunctionId;
        /**
         * The cause of the worker's failure, or {@code null}.
         */
        @JsonProperty("failure-cause")
        public final String failureCause;
        /**
         * The security section.
         */
        @JsonProperty("security")
        public final SecurityInfo securityInfo;
        /**
         * The request section.
         */
        @JsonProperty("request-info")
        public final RequestInfo requestInfo;
        /**
         * The content stream section.
         */
        @JsonProperty("content-stream")
        public final ContentStoreInfo contentStoreInfo;
        /**
         * The thread pool information.
         */
        @JsonProperty("thread-pool")
        public final Map<String, Object> threadPoolInfo;
        /**
         * The thread dump, or {@code null}.
         */
        @JsonProperty("thread-dump")
        public final ObjectNode threadDump;

        WorkerInfo(WorkerStatus status,
                   String specificationId,
                   String name,
                   String started,
                   String ended,
                   String duration,
                   String startFunction,
                   String startFunctionId,
                   String failureCause,
                   SecurityInfo securityInfo,
                   RequestInfo requestInfo,
                   ContentStoreInfo contentStoreInfo,
                   Map<String, Object> threadPoolInfo,
                   ObjectNode threadDump) {
            this.status = status;
            this.specificationId = specificationId;
            this.name = name;
            this.started = started;
            this.ended = ended;
            this.duration = duration;
            this.startFunction = startFunction;
            this.startFunctionId = startFunctionId;
            this.failureCause = failureCause;
            this.securityInfo = securityInfo;
            this.requestInfo = requestInfo;
            this.contentStoreInfo = contentStoreInfo;
            this.threadPoolInfo = threadPoolInfo;
            this.threadDump = threadDump;
        }

        /**
         * The specification's name.
         *
         * @return the name
         */
        @JsonIgnore
        public String getName() {
            return name;
        }
    }

    /**
     * A snapshot of a worker's security section.
     */
    @SuppressWarnings("WeakerAccess")
    public static class SecurityInfo {
        /**
         * The name of the SSL bundle, or {@code null}.
         */
        @JsonProperty("ssl-bundle-name")
        public final String sslBundleName;

        SecurityInfo(String sslBundleName) {
            this.sslBundleName = sslBundleName;
        }
    }

    /**
     * A snapshot of a worker's request section.
     */
    @SuppressWarnings("WeakerAccess")
    public static class RequestInfo {
        /**
         * How long a connection may take to open, an ISO-8601 duration, or {@code null} before the run starts.
         */
        @JsonProperty("http-connect-timeout")
        public final String httpConnectTimeout;
        /**
         * How long an attempt waits for its answer, an ISO-8601 duration, or {@code null} before the run starts.
         */
        @JsonProperty("http-request-timeout")
        public final String httpRequestTimeout;
        /**
         * The request headers, values by name.
         */
        @JsonProperty("request-headers")
        public final Map<String, List<String>> requestHeaders;
        /**
         * The number of completed requests.
         */
        @JsonProperty("request-count")
        public final Long requestCount;
        /**
         * The average number of completed requests per second since the worker started.
         */
        @JsonProperty("avg-requests-per-second")
        public final Float averageRequestPerSecond;
        /**
         * The duration of the last request in milliseconds.
         */
        @JsonProperty("last-request-duration-millis")
        public final Long lastRequestDurationMillis;
        /**
         * The average request duration in milliseconds.
         */
        @JsonProperty("avg-request-duration-millis")
        public final Integer averageRequestDurationMillis;
        /**
         * The number of requests retried after a failure.
         */
        @JsonProperty("retry-on-failure-count")
        public final Long retryOnFailureCount;
        /**
         * The prefetch threshold.
         */
        @JsonProperty("prefetch-threshold")
        public final int prefetchThreshold;
        /**
         * The prefetch count.
         */
        @JsonProperty("prefetch-count")
        public final Long prefetchCount;
        /**
         * The total expected count.
         */
        @JsonProperty("expected-count")
        public final Long expectedCount;
        /**
         * The total completed count.
         */
        @JsonProperty("completed-count")
        public final Long completedCount;

        RequestInfo(String httpConnectTimeout, String httpRequestTimeout, Map<String, List<String>> requestHeaders, Long requestCount, Float averageRequestPerSecond, Long lastRequestDurationMillis, Integer averageRequestDurationMillis, Long retryOnFailureCount, int prefetchThreshold
                , Long prefetchCount, Long expectedCount, Long completedCount) {
            this.httpConnectTimeout = httpConnectTimeout;
            this.httpRequestTimeout = httpRequestTimeout;
            this.requestHeaders = requestHeaders;
            this.requestCount = requestCount;
            this.averageRequestPerSecond = averageRequestPerSecond;
            this.lastRequestDurationMillis = lastRequestDurationMillis;
            this.averageRequestDurationMillis = averageRequestDurationMillis;
            this.retryOnFailureCount = retryOnFailureCount;
            this.prefetchThreshold = prefetchThreshold;
            this.prefetchCount = prefetchCount;
            this.expectedCount = expectedCount;
            this.completedCount = completedCount;
        }
    }

    /**
     * A snapshot of a worker's content stream section.
     */
    @JsonPropertyOrder({"topic", "start-position", "last-position"})
    @SuppressWarnings("WeakerAccess")
    public static class ContentStoreInfo {
        /**
         * The topic.
         */
        @JsonProperty("topic")
        public final String topic;
        /**
         * The start position.
         */
        @JsonProperty("start-position")
        public final String startPosition;
        /**
         * The last position.
         */
        @JsonProperty("last-position")
        public final String lastPosition;
        /**
         * The content stream's own information, rendered inline ({@link #contentStreamProperties()}).
         */
        @JsonIgnore
        public final HealthContentStreamMonitor.ContentStreamInfo contentStream;

        ContentStoreInfo(String topic, String startPosition, String lastPosition, HealthContentStreamMonitor.ContentStreamInfo contentStream) {
            this.topic = topic;
            this.startPosition = startPosition;
            this.lastPosition = lastPosition;
            this.contentStream = contentStream;
        }

        /**
         * The topic.
         *
         * @return the topic
         */
        @JsonIgnore
        public String getTopic() {
            return topic;
        }

        /**
         * The content stream's own information as the health endpoint names it, after the positions, in this order; a
         * value that is not there is left out, and so is the whole part before the run has started.
         *
         * @return the names and values
         */
        @JsonAnyGetter
        public Map<String, Object> contentStreamProperties() {
            Map<String, Object> properties = new LinkedHashMap<>();
            HealthContentStreamMonitor.ContentStreamInfo info = contentStream;
            if (info == null) {
                return properties;
            }
            put(properties, "last-seen", info.lastSeenTimestamp);
            put(properties, "page-document-count", info.paginationDocumentCount);
            put(properties, "avg-page-document-size-bytes", info.averagePaginationDocumentSize);
            put(properties, "last-page-document-write-duration-millis", info.lastPaginationDocumentWriteDuration);
            put(properties, "avg-page-document-write-duration-millis", info.averagePaginationDocumentWriteDuration);
            put(properties, "page-entry-count", info.paginationEntryBufferCount);
            put(properties, "avg-page-entry-size-bytes", info.averagePaginationEntryBufferSize);
            put(properties, "entry-document-count", info.documentBufferCount);
            put(properties, "avg-entry-document-size-bytes", info.averageDocumentBufferSize);
            put(properties, "published-position-count", info.publishedPositionCount);
            put(properties, "last-published-position-write-duration-millis", info.lastPublishWriteDuration);
            put(properties, "avg-published-position-write-duration-millis", info.averagePublishWriteDuration);
            return properties;
        }

        private static void put(Map<String, Object> properties, String name, Object value) {
            if (value != null) {
                properties.put(name, value);
            }
        }
    }

}
