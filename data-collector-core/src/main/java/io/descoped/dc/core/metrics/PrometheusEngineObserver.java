package io.descoped.dc.core.metrics;

import io.descoped.dc.api.observer.ContentEvent;
import io.descoped.dc.api.observer.EngineObserver;
import io.descoped.dc.api.observer.HostEvent;
import io.descoped.dc.api.observer.FunctionEvent;
import io.descoped.dc.api.observer.Observation;
import io.descoped.dc.api.observer.RequestEvent;
import io.descoped.dc.api.observer.RequestObservation;
import io.descoped.dc.api.observer.WorkerEvent;
import io.descoped.dc.core.limits.HostLimiters;
import io.descoped.dc.core.limits.HostState;
import io.prometheus.metrics.core.datapoints.Timer;
import io.prometheus.metrics.core.metrics.Counter;
import io.prometheus.metrics.core.metrics.CounterWithCallback;
import io.prometheus.metrics.core.metrics.GaugeWithCallback;
import io.prometheus.metrics.core.metrics.Histogram;

import java.time.Duration;
import java.time.Instant;
import java.util.Locale;
import java.util.Objects;

/**
 * The engine's Prometheus metrics, in the default registry: the client and content store metrics of 2.x, under the
 * same names, labels and buckets, the metrics of workers, retries, pages and items, and those of the host limiter: by
 * host, the cuts, the pauses, the blocks and the retries refused, and, of the hosts the server's tasks share, the
 * limit, the requests in flight and the spacing between two starts.
 */
public class PrometheusEngineObserver implements EngineObserver {

    private static final String LOCATION = "location";
    private static final String TOPIC = "topic";
    private static final String HOST = "host";
    private static final String WINDOW = "window";

    static final Counter requestStartedCount = Counter.builder()
            .name("dc_client_request_started")
            .help("Started requests")
            .labelNames(LOCATION)
            .register();

    static final Counter requestCompletedCount = Counter.builder()
            .name("dc_client_request_completed")
            .help("Completed requests")
            .labelNames(LOCATION, "statusCode", "emptyResponse")
            .register();

    static final Counter requestFailureCount = Counter.builder()
            .name("dc_client_request_failure")
            .help("Failed requests")
            .labelNames(LOCATION)
            .register();

    static final Histogram requestDurationHistogram = Histogram.builder()
            .name("dc_client_request_duration")
            .help("Request duration")
            .labelNames(LOCATION)
            .classicOnly()
            .classicUpperBounds(HistogramBuckets.simpleclient())
            .register();

    static final Counter requestRetryCount = Counter.builder()
            .name("dc_client_request_retry")
            .help("Requests tried again after a failure")
            .labelNames(LOCATION)
            .register();

    static final Counter writePaginationPageContent = Counter.builder()
            .name("dc_content_stream_pagination_page_publish_count")
            .help("Number of written pagination pages")
            .labelNames(TOPIC)
            .register();

    static final Histogram writePaginationPageContentDuration = Histogram.builder()
            .name("dc_content_stream_pagination_page_publish_duration")
            .help("Pagination page write duration")
            .labelNames(TOPIC)
            .classicOnly()
            .classicUpperBounds(HistogramBuckets.simpleclient())
            .register();

    static final Counter bufferPaginationPageEntryContent = Counter.builder()
            .name("dc_content_stream_buffer_pagination_entry_count")
            .help("Buffer pagination entry count")
            .labelNames(TOPIC)
            .register();

    static final Counter bufferPageEntryDocumentContent = Counter.builder()
            .name("dc_content_stream_buffer_entry_document_count")
            .help("Buffer entry document count")
            .labelNames(TOPIC)
            .register();

    static final Counter publishPositionContent = Counter.builder()
            .name("dc_content_stream_pagination_entry_publish_position_count")
            .help("Number of published positions")
            .labelNames(TOPIC)
            .register();

    static final Histogram publishPositionContentDuration = Histogram.builder()
            .name("dc_content_stream_pagination_entry_publish_position_duration")
            .help("Published position write duration")
            .labelNames(TOPIC)
            .classicOnly()
            .classicUpperBounds(HistogramBuckets.simpleclient())
            .register();

    static final Counter workerStartedCount = Counter.builder()
            .name("dc_worker_started")
            .help("Started workers")
            .labelNames("specification")
            .register();

    static final Counter workerFinishedCount = Counter.builder()
            .name("dc_worker_finished")
            .help("Finished workers, by how they ended")
            .labelNames("specification", "status")
            .register();

    static final Counter paginationPageCount = Counter.builder()
            .name("dc_pagination_page")
            .help("Pages completed by feeds")
            .labelNames("node")
            .register();

    static final Counter parallelEntryCount = Counter.builder()
            .name("dc_parallel_entry")
            .help("Items whose steps started")
            .register();

    static final Counter hostCutCount = Counter.builder()
            .name("dc_host_limit_cut")
            .help("Cuts of the most requests at once to a host")
            .labelNames(HOST)
            .register();

    static final Counter hostPauseCount = Counter.builder()
            .name("dc_host_pause")
            .help("Pauses of a host, as its Retry-After asked")
            .labelNames(HOST)
            .register();

    static final Counter hostBlockCount = Counter.builder()
            .name("dc_host_block")
            .help("Blocks of dc by a host")
            .labelNames(HOST)
            .register();

    static final Counter hostRetryRefusedCount = Counter.builder()
            .name("dc_host_retry_refused")
            .help("Failed requests not tried again: the host's retry budget was spent, or it blocked dc")
            .labelNames(HOST)
            .register();

    static final GaugeWithCallback hostLimit = GaugeWithCallback.builder()
            .name("dc_host_limit")
            .help("The most requests at once to a host, of the hosts the server's tasks share")
            .labelNames(HOST)
            .callback(callback -> HostLimiters.shared().hosts()
                    .forEach(host -> callback.call(host.limit(), host.host())))
            .register();

    static final GaugeWithCallback hostInFlight = GaugeWithCallback.builder()
            .name("dc_host_in_flight")
            .help("The requests in flight to a host, of the hosts the server's tasks share")
            .labelNames(HOST)
            .callback(callback -> HostLimiters.shared().hosts()
                    .forEach(host -> callback.call(host.inFlight(), host.host())))
            .register();

    static final GaugeWithCallback hostSpacing = GaugeWithCallback.builder()
            .name("dc_host_spacing_seconds")
            .help("The time between two starts of requests to a host, of the hosts the server's tasks share")
            .labelNames(HOST)
            .callback(callback -> HostLimiters.shared().hosts()
                    .forEach(host -> callback.call(host.spacing().toNanos() / 1e9, host.host())))
            .register();

    static final GaugeWithCallback hostBudgetUnits = GaugeWithCallback.builder()
            .name("dc_host_budget_units")
            .help("The units of a budget of a host in its window, of the hosts the server's tasks share")
            .labelNames(HOST, WINDOW)
            .callback(callback -> HostLimiters.shared().hosts().forEach(host -> host.budgets()
                    .forEach(budget -> callback.call((double) budget.units(), label(host.host()), window(budget)))))
            .register();

    static final GaugeWithCallback hostBudgetLeft = GaugeWithCallback.builder()
            .name("dc_host_budget_left")
            .help("What is left of a budget of a host in its window now, of the hosts the server's tasks share")
            .labelNames(HOST, WINDOW)
            .callback(callback -> HostLimiters.shared().hosts().forEach(host -> host.budgets()
                    .forEach(budget -> callback.call((double) budget.left(), label(host.host()), window(budget)))))
            .register();

    static final CounterWithCallback hostUnitsSpent = CounterWithCallback.builder()
            .name("dc_host_units_spent")
            .help("The units spent of a budget of a host, of the hosts the server's tasks share")
            .labelNames(HOST, WINDOW)
            .callback(callback -> HostLimiters.shared().hosts().forEach(host -> host.budgets()
                    .forEach(budget -> callback.call((double) budget.total(), label(host.host()), window(budget)))))
            .register();

    static final Counter hostBudgetWaitCount = Counter.builder()
            .name("dc_host_budget_wait")
            .help("Requests that waited for the units of a budget of their host")
            .labelNames(HOST)
            .register();

    static final Counter hostBudgetEndedCount = Counter.builder()
            .name("dc_host_budget_ended")
            .help("Runs whose work on a host a budget of the host ended")
            .labelNames(HOST)
            .register();

    /**
     * Creates the observer; the engine finds it with {@link java.util.ServiceLoader}.
     */
    public PrometheusEngineObserver() {
        // the metrics are registered once, with the class
    }

    @Override
    public void workerStarted(WorkerEvent worker) {
        workerStartedCount.labelValues(label(worker.specificationId())).inc();
    }

    @Override
    public void workerFinished(WorkerEvent worker, String status) {
        workerFinishedCount.labelValues(label(worker.specificationId()), label(status)).inc();
    }

    @Override
    public RequestObservation requestStarted(RequestEvent request) {
        String location = label(request.location());
        Timer timer = requestDurationHistogram.labelValues(location).startTimer();
        requestStartedCount.labelValues(location).inc();
        return new RequestObservation() {
            @Override
            public void responded(int statusCode, boolean emptyResponse) {
                requestCompletedCount.labelValues(location, String.valueOf(statusCode), String.valueOf(emptyResponse)).inc();
            }

            @Override
            public void failed(Throwable failure) {
                requestFailureCount.labelValues(location).inc();
            }

            @Override
            public void close() {
                timer.observeDuration();
            }
        };
    }

    @Override
    public void requestRetried(RequestEvent request, int attempt) {
        requestRetryCount.labelValues(label(request.location())).inc();
    }

    @Override
    public void operationFailed(RequestEvent request, Throwable failure) {
        requestFailureCount.labelValues(label(request.location())).inc();
    }

    @Override
    public void pageCompleted(FunctionEvent feed) {
        paginationPageCount.labelValues(label(feed.function())).inc();
    }

    @Override
    public void entryFannedOut(FunctionEvent parallel) {
        parallelEntryCount.inc();
    }

    @Override
    public Observation addingPage(ContentEvent content) {
        String topic = label(content.topic());
        Timer timer = writePaginationPageContentDuration.labelValues(topic).startTimer();
        // counted whether or not the page is written, as in 2.x
        return new Observation() {
            @Override
            public void close() {
                timer.observeDuration();
                writePaginationPageContent.labelValues(topic).inc();
            }
        };
    }

    @Override
    public void entryBuffered(ContentEvent content) {
        bufferPaginationPageEntryContent.labelValues(label(content.topic())).inc();
    }

    @Override
    public void documentBuffered(ContentEvent content) {
        bufferPageEntryDocumentContent.labelValues(label(content.topic())).inc();
    }

    @Override
    public Observation publishing(ContentEvent content, int positions) {
        String topic = label(content.topic());
        Timer timer = publishPositionContentDuration.labelValues(topic).startTimer();
        // counted whether or not the positions are published, as in 2.x
        return new Observation() {
            @Override
            public void close() {
                timer.observeDuration();
                publishPositionContent.labelValues(topic).inc(positions);
            }
        };
    }

    @Override
    public void limitChanged(HostEvent host, int from, int to, String why) {
        if (to < from) {
            hostCutCount.labelValues(label(host.host())).inc();
        }
    }

    @Override
    public void hostPaused(HostEvent host, Instant until, String why) {
        hostPauseCount.labelValues(label(host.host())).inc();
    }

    @Override
    public void hostBlocked(HostEvent host, String why, boolean last) {
        hostBlockCount.labelValues(label(host.host())).inc();
    }

    @Override
    public void retryRefused(HostEvent host) {
        hostRetryRefusedCount.labelValues(label(host.host())).inc();
    }

    @Override
    public void hostBudgetWaited(HostEvent host, Duration wait, String what) {
        hostBudgetWaitCount.labelValues(label(host.host())).inc();
    }

    @Override
    public void hostBudgetEnded(HostEvent host, String what) {
        hostBudgetEndedCount.labelValues(label(host.host())).inc();
    }

    // the window of a budget as a label: its length in lower case, and fixed when it is: 1h, 24h fixed
    private static String window(HostState.BudgetState budget) {
        return budget.window().toString().substring(2).toLowerCase(Locale.ROOT) + (budget.fixed() ? " fixed" : "");
    }

    // prometheus: a label is never null
    private static String label(String value) {
        return Objects.toString(value, "");
    }
}
