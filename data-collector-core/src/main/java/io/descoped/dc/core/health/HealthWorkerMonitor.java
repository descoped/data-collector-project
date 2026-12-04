package io.descoped.dc.core.health;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonPropertyOrder;
import com.fasterxml.jackson.annotation.JsonUnwrapped;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.descoped.dc.api.content.HealthContentStreamMonitor;
import io.descoped.dc.api.health.HealthResourceUtils;
import io.descoped.dc.api.node.Base;
import io.descoped.dc.api.observer.EngineObserver;
import io.descoped.dc.api.observer.NodeEvent;
import io.descoped.dc.api.observer.PositionEvent;
import io.descoped.dc.api.observer.RunEvent;
import io.descoped.dc.api.observer.WorkerEvent;
import io.descoped.dc.api.util.CommonUtils;
import io.descoped.dc.api.util.JsonParser;
import io.descoped.dc.core.executor.WorkerStatus;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.math.RoundingMode;
import java.text.DecimalFormat;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

/**
 * The health state of one worker: an engine observer that hears the events of that worker only, known by its id,
 * and keeps what they tell. {@link #build()} takes a snapshot of it as a {@link WorkerInfo}. The content stream
 * section shows the content store's own monitor, which is given when the monitor is made and shown from the start of
 * the run.
 * <p>
 * The events come on the worker's thread and on its pool's. Each value is an atomic reference or counter of its own,
 * written by one event and read by a snapshot on another thread, such as one of {@code /health}; a snapshot is not
 * taken at one instant of the run.
 */
public class HealthWorkerMonitor implements EngineObserver {

    private static final Logger LOG = LoggerFactory.getLogger(HealthWorkerMonitor.class);
    // a node's class is the record of its kind in the node package; the start node is shown by its class
    private static final String NODE_PACKAGE = Base.class.getPackageName() + ".";

    private final UUID workerId;
    private final HealthContentStreamMonitor contentStreamMonitor;

    final AtomicReference<RunEvent> runRef = new AtomicReference<>();
    final AtomicReference<WorkerStatus> statusRef = new AtomicReference<>();
    final AtomicLong startedRef = new AtomicLong(0);
    final AtomicLong endedRef = new AtomicLong(0);
    final AtomicReference<String> failureCauseRef = new AtomicReference<>();
    final AtomicReference<ObjectNode> threadDumpNodeRef = new AtomicReference<>();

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
                ObjectNode threadDumpNode = JsonParser.createJsonParser().mapper().convertValue(new HealthThreadsResource().resource(), ObjectNode.class);
                threadDumpNodeRef.set(threadDumpNode);
                failureCauseRef.set(CommonUtils.captureStackTrace(failure));
            } catch (RuntimeException e) {
                LOG.error("Error occurred during serialization of HealthThreadsResource!\n{}", CommonUtils.captureStackTrace(e));
            }
        }
    }

    @Override
    public void attemptFailed(NodeEvent operation, int attempt) {
        if (mine(operation.workerId())) {
            requestRetryOnFailureCountRef.incrementAndGet();
        }
    }

    @Override
    public void requestCompleted(NodeEvent operation, Duration duration) {
        if (!mine(operation.workerId())) {
            return;
        }
        completedRequestCountRef.incrementAndGet();
        lastRequestDurationMilliSecondsRef.set(duration.toMillis());
        requestDurationMilliSecondsRef.addAndGet(duration.toMillis());
    }

    @Override
    public void paginateStarted(NodeEvent paginate, int prefetchThreshold) {
        if (mine(paginate.workerId())) {
            prefetchThresholdRef.set(prefetchThreshold);
        }
    }

    @Override
    public void pageStarted(NodeEvent paginate) {
        if (mine(paginate.workerId())) {
            prefetchCountRef.incrementAndGet();
        }
    }

    @Override
    public void pageEntriesCompleted(NodeEvent paginate) {
        if (mine(paginate.workerId())) {
            prefetchCountRef.decrementAndGet();
        }
    }

    @Override
    public void positionsExpected(NodeEvent paginate, int count) {
        if (mine(paginate.workerId())) {
            totalExpectedCountRef.addAndGet(count);
        }
    }

    @Override
    public void positionsCompleted(NodeEvent paginate, int count) {
        if (mine(paginate.workerId())) {
            totalCompletedCountRef.addAndGet(count);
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

    @Override
    public void positionRead(PositionEvent position) {
        if (mine(position.workerId())) {
            lastPositionRef.set(position.position());
        }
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
                run == null ? null : NODE_PACKAGE + run.start().type(),
                run == null ? null : run.start().id(),
                failureCauseRef.get(),
                new SecurityInfo(settings == null ? null : settings.sslBundleName()),
                requestInfo(settings, started),
                contentStoreInfo(run),
                threadPoolInfo(settings),
                threadDumpNodeRef.get());
    }

    private RequestInfo requestInfo(RunEvent.Settings settings, long started) {
        long now = System.currentTimeMillis();
        Float averageRequestPerSecond = HealthResourceUtils.divide(completedRequestCountRef.get(), (now - started) / 1000);
        DecimalFormat df = new DecimalFormat("#.##");
        df.setRoundingMode(RoundingMode.UP);
        averageRequestPerSecond = Float.parseFloat(df.format(averageRequestPerSecond));

        float averageRequestDurationMillis = HealthResourceUtils.divide(requestDurationMilliSecondsRef.get(), completedRequestCountRef.get());

        return new RequestInfo(
                settings == null ? 0 : settings.clientTimeoutSeconds(),
                settings == null ? 0 : settings.requestTimeoutSeconds(),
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
                streamMonitor == null ? null : streamMonitor.build()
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
        public final ObjectNode threadDumpNode;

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
                   ObjectNode threadDumpNode) {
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
            this.threadDumpNode = threadDumpNode;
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
         * The HTTP client's timeout in seconds.
         */
        @JsonProperty("http-client-timeout-seconds")
        public final Integer httpClientTimeoutSeconds;
        /**
         * The HTTP request's timeout in seconds.
         */
        @JsonProperty("http-request-timeout-seconds")
        public final Integer httpRequestTimeoutSeconds;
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

        RequestInfo(Integer httpClientTimeoutSeconds, Integer httpRequestTimeoutSeconds, Map<String, List<String>> requestHeaders, Long requestCount, Float averageRequestPerSecond, Long lastRequestDurationMillis, Integer averageRequestDurationMillis, Long retryOnFailureCount, int prefetchThreshold
                , Long prefetchCount, Long expectedCount, Long completedCount) {
            this.httpClientTimeoutSeconds = httpClientTimeoutSeconds;
            this.httpRequestTimeoutSeconds = httpRequestTimeoutSeconds;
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
         * The content stream's own information, rendered inline.
         */
        @JsonUnwrapped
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
    }

}
