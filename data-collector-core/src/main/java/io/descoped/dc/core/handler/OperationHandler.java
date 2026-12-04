package io.descoped.dc.core.handler;

import io.descoped.dc.api.ConfigurationMap;
import io.descoped.dc.api.CorrelationIds;
import io.descoped.dc.api.PageContext;
import io.descoped.dc.api.content.HttpRequestInfo;
import io.descoped.dc.api.content.PageDocument;
import io.descoped.dc.api.context.ExecutionContext;
import io.descoped.dc.api.error.ExecutionException;
import io.descoped.dc.api.http.Client;
import io.descoped.dc.api.http.Headers;
import io.descoped.dc.api.http.Request;
import io.descoped.dc.api.http.Response;
import io.descoped.dc.api.node.Operation;
import io.descoped.dc.api.plan.PlanStep;
import io.descoped.dc.api.security.Masking;
import io.descoped.dc.api.util.CommonUtils;
import io.descoped.dc.core.el.CompiledTexts;
import io.descoped.dc.core.el.ExpressionScope;
import io.descoped.dc.core.executor.Executor;
import io.descoped.dc.core.executor.SpecificationRun;
import io.descoped.dc.core.health.HealthWorkerMonitor;
import io.descoped.dc.api.observer.WorkerEvent;
import io.descoped.dc.core.observer.EngineObservers;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

/**
 * The base of the handlers of HTTP operations: it sends the request with the specification's headers (or, when it has
 * none, the worker's) and the node's headers to the evaluated URL, retries on errors, validates the response, adds the
 * page to the content store when the paginate handler asks for it, and executes the node's steps on the response.
 *
 * @param <T> the type of operation node the handler executes
 */
public abstract class OperationHandler<T extends Operation> extends AbstractNodeHandler<T> {

    // the state that holds the plan step of the retry-while rule of a GET
    static final String RETRY_WHILE = "RETRY_WHILE";

    private static final String RETRY_COUNT = "data.collector.http.request.retryCount";

    private static final String NAP_ON_RETRY = "data.collector.http.request.napOnRetryInMillis";

    private static final Logger LOG = LoggerFactory.getLogger(OperationHandler.class);

    /**
     * Creates a handler for the plan step of an operation.
     *
     * @param step the step to execute, whose node is of the handler's type
     */
    protected OperationHandler(PlanStep step) {
        super(step);
    }

    // the specification's headers, each a template filled in the request's scope as a node's header is; when the
    // specification has none, the headers given to the worker (the global state's), which are values, as they were
    // given: the two sets are not merged
    static void copyInputHeadersToRequestBuilder(ExecutionContext input, Request.Builder requestBuilder) {
        SpecificationRun run = input.services().get(SpecificationRun.class);
        if (run != null && run.headers() != null) {
            fillHeaders(run.headers().asMap(), "the specification's headers", input, requestBuilder);
            return;
        }
        Headers workerHeaders = input.state(Headers.class);
        if (workerHeaders != null) {
            workerHeaders.asMap().forEach((name, values) -> values.forEach(value -> requestBuilder.header(name, value)));
        }
    }

    static void copyNodeHeadersToRequestBuilder(Operation node, ExecutionContext context, Request.Builder requestBuilder) {
        if (node.headers() != null) {
            fillHeaders(node.headers(), "headers", context, requestBuilder);
        }
    }

    // each value a template; the field a null names is the header's, as field[name]
    private static void fillHeaders(Map<String, List<String>> headers, String field, ExecutionContext context,
                                    Request.Builder requestBuilder) {
        CompiledTexts texts = CompiledTexts.of(context);
        ExpressionScope scope = ExpressionScope.of(context);
        for (Map.Entry<String, List<String>> headerEntry : headers.entrySet()) {
            String name = headerEntry.getKey();
            for (String value : headerEntry.getValue()) {
                requestBuilder.header(name, texts.template(value).text(scope, field + "[" + name + "]"));
            }
        }
    }

    private String evaluatedUrl(ExecutionContext context) {
        String url = Objects.requireNonNull(text(node.url()), "The request has no URL");
        return CompiledTexts.of(context).template(url).text(ExpressionScope.of(context), "url");
    }

    int beforeRequest(ExecutionContext input) {
        // prepare get request
        ConfigurationMap configurationMap = input.services().get(ConfigurationMap.class);
        return configurationMap != null ? Integer.parseInt(configurationMap.get("data.collector.http.request.timeout.seconds")) : 15;
    }

    Response doRequest(ExecutionContext input, int requestTimeout, Request.Builder requestBuilder) {
        // prepare request headers
        copyInputHeadersToRequestBuilder(input, requestBuilder);
        copyNodeHeadersToRequestBuilder(node, input, requestBuilder);

        // evaluate url with expressions
        String url = evaluatedUrl(input);
        requestBuilder.url(url);

        // the URL, for the engine observers when a GET step fails (GetHandler)
        input.state("PROMETHEUS_METRICS_REQUEST_URL", url);

        // execute http get
        Client client = input.services().get(Client.class);
        Request request = requestBuilder.build();
        long currentMillisSeconds = System.currentTimeMillis();

        // override default retry count
        ConfigurationMap configurationMap = input.services().get(ConfigurationMap.class);
        int retryCount = configurationMap.contains(RETRY_COUNT) ? Integer.parseInt(configurationMap.get(RETRY_COUNT)) : 3;
        int napOnRetryInMillis = configurationMap.contains(NAP_ON_RETRY) ? Integer.parseInt(configurationMap.get(NAP_ON_RETRY)) : 150;

        /*
         * Execute Request
         */
        AtomicReference<Exception> lastFailure = new AtomicReference<>();
        Response response = sendAndRetryRequestOnError(input, client, request, requestTimeout, retryCount, napOnRetryInMillis, lastFailure);

        long futureMillisSeconds = System.currentTimeMillis();
        long durationMillisSeconds = futureMillisSeconds - currentMillisSeconds;

        HealthWorkerMonitor monitor = input.services().get(HealthWorkerMonitor.class);
        if (monitor != null) {
            monitor.request().incrementCompletedRequestCount();
            monitor.request().updateLastRequestDurationMillisSeconds(durationMillisSeconds);
            monitor.request().addRequestDurationMillisSeconds(durationMillisSeconds);
        }
        EngineObservers.instance().requestCompleted(EngineObservers.nodeEvent(input, node), Duration.ofMillis(durationMillisSeconds));

        if (response == null) {
            // the failure of the last attempt is the cause, so the run's failure says why
            throw new IllegalStateException("No response received. An unhandled error occurred: " + Masking.url(request.url()), lastFailure.get());
        }

        // prepare http-request-info used by content producer; the manifest keeps the names of secret headers, not their values
        Masking masking = Masking.of(configurationMap);
        HttpRequestInfo httpRequestInfo = new HttpRequestInfo(CorrelationIds.create(input), url, response.statusCode(),
                masking.headers(request.headers()), masking.headers(response.headers()), durationMillisSeconds);
        input.state(HttpRequestInfo.class, httpRequestInfo);

        // add page content
        boolean addPageContent = input.state(PaginateHandler.ADD_PAGE_CONTENT) != null && (Boolean) input.state(PaginateHandler.ADD_PAGE_CONTENT);

        // the page is committed when it is complete (PaginationLifecycle), so an empty page or one in flight is not (#71)
        if (addPageContent) {
            String topicName = topic(input);
            if (topicName == null) {
                throw new IllegalStateException("Unable to resolve topic!");
            }
            // TODO consider to expand with EL and Query
            String positionVariable = input.state(PaginateHandler.ADD_PAGE_CONTENT_TO_POSITION);
            if (positionVariable == null || positionVariable.isBlank()) {
                throw new ExecutionException(String.format("The position is undefined for %s.addPageContent(positionVariable)!", node.id()));
            }
            Object position = input.variable(positionVariable);

            if (position == null) {
                throw new ExecutionException(String.format("Unable to resolve position for function %s.addPageContent(%s)!", node.id(), positionVariable));
            }
            input.state(PageDocument.class, new PageDocument(topicName, position.toString(), "page", response.body(), httpRequestInfo));
            input.releaseState(PaginateHandler.ADD_PAGE_CONTENT);
        }
        return response;
    }

    ExecutionContext handleResponse(ExecutionContext input, Response response) {
        // create output
        ExecutionContext accumulated = ExecutionContext.empty();
        accumulated.state(Response.class, response);

        PageContext.Builder pageContextBuilder = new PageContext.Builder();
        pageContextBuilder.addNextPositionVariableNames(node.returnVariables());
        PageDocument pageDocument = input.state(PageDocument.class);
        if (pageDocument != null) {
            pageContextBuilder.pageDocument(pageDocument);
            input.releaseState(PageDocument.class);
        }

        // handle step nodes and captures exceptions
        AtomicReference<Throwable> failureCause = new AtomicReference<>();
        for (PlanStep child : step.children("steps")) {
            ExecutionContext stepInput = ExecutionContext.of(input).merge(accumulated);
            stepInput.state(PageContext.Builder.class, pageContextBuilder);
            // the body handler belongs to this operation: a request in a step reads its own response, and must not
            // take over (and restart) the file this operation's response is streamed from; the steps read that file
            // through the response
            if (stepInput.state(io.descoped.dc.api.http.BodyHandler.class) != null) {
                stepInput.releaseState(io.descoped.dc.api.http.BodyHandler.class);
            }

            try {
                ExecutionContext stepOutput = Executor.execute(child, stepInput);
                accumulated.merge(stepOutput);
            } catch (Exception e) {
                // the first failure ends the operation: the steps after it would run on what the failed step left
                failureCause.set(e);
                break;
            }
        }

        // return only variables declared in returnVariables
        ExecutionContext output = ExecutionContext.of(accumulated); //.merge(correlationIdsAfterChildren.context());
        node.returnVariables().forEach(variableKey -> output.state(variableKey, accumulated.state(variableKey)));

        // if a step handler did not build a PageContext, we gather what we have an pass it on. This occurs when any of SequenceHandler, NextPageHandler or ParallelHandler was not executed
        PageContext pageContext = accumulated.state(PageContext.class);
        if (pageContext == null) {
            pageContext = pageContextBuilder.build();
        }
        output.state(PageContext.class, pageContext);

        // graceful exception handling
        Throwable stepNodeThrowable = failureCause.get();
        if (stepNodeThrowable instanceof EndOfStreamException) {
            output.state(PageContext.class).setEndOfStream(true);
        } else if (stepNodeThrowable instanceof RuntimeException runtimeException) {
            throw runtimeException;
        } else if (stepNodeThrowable instanceof Error error) {
            throw error;
        } else if (stepNodeThrowable instanceof Exception) {
            throw new ExecutionException(stepNodeThrowable);
        }

        return output;
    }

    // null when every attempt failed: an error, or a response its validators refused; lastFailure then holds the last one
    private Response sendAndRetryRequestOnError(ExecutionContext context, Client client, Request request, int requestTimeout, int retryCount, int napOnRetryInMillis,
                                                AtomicReference<Exception> lastFailure) {
        for (int retry = 0; retry < retryCount; retry++) {
            try {
                if (context.state(RETRY_WHILE) != null) {
                    return sendWhileTheRuleMatches(context, client, request, requestTimeout);
                }
                // default handling
                return executeRequest(context, client, request, requestTimeout, false);

            } catch (Exception e) {
                // an interrupted thread (the worker is being stopped) does not try again
                if (Thread.currentThread().isInterrupted()) {
                    throw e instanceof RuntimeException runtimeException ? runtimeException : new ExecutionException(e);
                }
                lastFailure.set(e);
                attemptFailed(context, request, retry, retryCount, e);
                nap(napOnRetryInMillis);
            }
        }
        return null;
    }

    // With retryWhile the request is sent again while the rule matches its response, and the rule's handler waits.
    // The response the rule lets through is returned only when it passes its validators, as without retryWhile.
    private Response sendWhileTheRuleMatches(ExecutionContext context, Client client, Request request, int requestTimeout) {
        Response response = null;
        boolean tryAgain = true;
        while (tryAgain) {
            response = executeRequest(context, client, request, requestTimeout, true);

            // execute RetryWhileHandler (match criteria and wait)
            PlanStep retryWhile = context.state(RETRY_WHILE);
            ExecutionContext retryWhileInput = ExecutionContext.empty().state(Request.class, request).state(Response.class, response);
            // the rule sees the request and its response only, and its event names the worker it runs for
            WorkerEvent worker = EngineObservers.worker(context);
            if (worker != null) {
                retryWhileInput.services().register(WorkerEvent.class, worker);
            }
            ExecutionContext retryWhileOutput = Executor.execute(retryWhile, retryWhileInput);
            tryAgain = retryWhileOutput.state(HttpStatusRetryWhileHandler.TRY_AGAIN);
        }
        validateResponse(context, request, response);
        return response;
    }

    // counts, reports and logs an attempt that failed
    private void attemptFailed(ExecutionContext context, Request request, int retry, int retryCount, Exception e) {
        HealthWorkerMonitor monitor = context.services().get(HealthWorkerMonitor.class);
        if (monitor != null) {
            monitor.request().incrementRequestRetryOnFailureCount();
        }
        EngineObservers.instance().attemptFailed(EngineObservers.nodeEvent(context, node), retry + 1);
        if (retry + 1 < retryCount) {
            EngineObservers.instance().requestRetried(EngineObservers.requestEvent(request.url()), retry + 1);
        }
        if (LOG.isErrorEnabled()) {
            LOG.error("Request error occurred - retrying {} of {}: {}\nCause: {}", retry + 1, retryCount, Masking.url(request.url()), CommonUtils.captureStackTrace(e));
        }
    }

    // propagate bodyHandler; a file handler receives one request's body, so a retry gets a new one of the same file
    private static io.descoped.dc.api.http.BodyHandler<?> bodyHandler(ExecutionContext context) {
        io.descoped.dc.api.http.BodyHandler<?> bodyHandler = context.state(io.descoped.dc.api.http.BodyHandler.class);
        if (bodyHandler instanceof FileBodyHandler fileBodyHandler && !fileBodyHandler.claim()) {
            FileBodyHandler next = fileBodyHandler.restart();
            next.claim();
            context.state(io.descoped.dc.api.http.BodyHandler.class, next);
            return next;
        }
        return bodyHandler;
    }

    private Response executeRequest(ExecutionContext context, Client client, Request request, int requestTimeout, boolean inRetryWhileState) {
        AtomicReference<Throwable> failureCause = new AtomicReference<>();

        io.descoped.dc.api.http.BodyHandler<?> bodyHandler = bodyHandler(context);

        CompletableFuture<Response> requestFuture = (bodyHandler == null ? client.sendAsync(request) : client.sendAsync(request, bodyHandler))
                .exceptionally(throwable -> {
                    failureCause.compareAndSet(null, throwable);

                    if (throwable instanceof RuntimeException runtimeException) {
                        throw runtimeException;
                    }
                    if (throwable instanceof Error error) {
                        throw error;
                    }
                    throw new ExecutionException(throwable);
                });

        try {
            Response response = requestFuture.get(requestTimeout, TimeUnit.SECONDS);

            if (!inRetryWhileState) validateResponse(context, request, response);

            // TODO should exception be rethrown
            if (failureCause.get() != null && LOG.isErrorEnabled()) {
                LOG.error("Captured completable exception: {}", CommonUtils.captureStackTrace(failureCause.get()));
            }

            return response;

        } catch (Exception e) {
            if (e instanceof InterruptedException) {
                Thread.currentThread().interrupt();
            }
            failureCause.compareAndSet(null, e);

            if (failureCause.get() instanceof RuntimeException runtimeException) {
                throw runtimeException;
            }
            if (failureCause.get() instanceof Error error) {
                throw error;
            }
            throw new ExecutionException(failureCause.get());
        }
    }

    private void validateResponse(ExecutionContext context, Request request, Response response) {
        // fire validation handlers
        if (response != null) {
            for (PlanStep responseValidator : step.children("responseValidators")) {
                Executor.execute(responseValidator, ExecutionContext.of(context).state(Request.class, request).state(Response.class, response));
            }
        }
    }

    private void nap(int millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

}
