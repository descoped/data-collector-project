package io.descoped.dc.core.engine;

import io.descoped.dc.api.CorrelationIds;
import io.descoped.dc.api.content.HttpRequestInfo;
import io.descoped.dc.api.error.ExecutionException;
import io.descoped.dc.api.http.BodyHandler;
import io.descoped.dc.api.http.Client;
import io.descoped.dc.api.http.Request;
import io.descoped.dc.api.http.Response;
import io.descoped.dc.api.model.Method;
import io.descoped.dc.api.model.Retry;
import io.descoped.dc.api.model.Value;
import io.descoped.dc.api.security.Masking;
import io.descoped.dc.core.document.FileBodyHandler;
import io.descoped.dc.core.document.TempFileBodyHandler;
import io.descoped.dc.core.value.Values;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Sends one request of a function: the headers (the source's, filled in from the specification's parameters, or else
 * the worker's as given, then those
 * of the request's login ({@link Logins}), then the request's own, filled in), the URL filled in, and, when it then
 * starts with {@code /}, after the source's URL, the body made once. An attempt that
 * fails (no answer in time, a refused connection, an answer {@code accept} does not take) is tried again after a nap,
 * up to the configured count; then the request fails with "No response received", the last failure its cause. With
 * {@code retry while}, the request is sent again after the rule's wait while its answer has the rule's status, with no
 * limit. A request whose answer does not come in time is cancelled. Every wait ends when the thread is interrupted,
 * and an interrupted attempt is not tried again.
 * <p>
 * A {@code 429} or a {@code 503} that neither {@code accept} nor {@code retry while} takes is a busy source: the next
 * attempt waits as its {@code Retry-After} says (seconds or an HTTP date, {@link RetryAfter}), and a wait longer than
 * {@code data.collector.http.retry-after.max} fails the request at once, saying so; without one, it backs off, from
 * {@code data.collector.http.backoff.first}, doubled after each attempt, to {@code data.collector.http.backoff.max},
 * each wait between half and all of that. Either wait is in place of the nap, and the attempt counts as every other.
 * Every attempt to the host of the source passes the source's limits ({@link HostLimits}) before it is sent.
 * <p>
 * Every request sends a {@code User-Agent}: the configuration's ({@code data.collector.http.user-agent}, by default
 * {@code data-collector/<version>}), unless the source's headers, the login's or the request's own set one.
 * <p>
 * A request with a login that is answered {@code 401}, which neither its {@code accept} nor its {@code retry while}
 * takes, renews the login and is sent again once with the new headers, which is not an attempt of its own; a second
 * {@code 401} is the request's failure, at once, as is a login that fails.
 * <p>
 * A {@code put} sends its body as a {@code post} does; a {@code delete} sends none. The body of a {@code get} that
 * splits an item stream goes to a temporary file, which is deleted when the request fails; otherwise the function
 * that fetched it deletes it when its steps end ({@link Fetched#deleteFile()}). Each failed attempt is told
 * ({@link EngineEvents#attemptFailed}), each attempt that is tried again, and the end of the request; a {@code get}
 * that fails tells that too.
 * <p>
 * In a dry run each request made is told to the {@link Rehearsal} with its URL as the dry run shows it: each name that
 * is secret, each setting and each call of a function written as the mask, in the source's URL too.
 */
final class RequestSender {

    private static final Logger LOG = LoggerFactory.getLogger(RequestSender.class);
    private static final int UNAUTHORIZED = 401;
    private static final int TOO_MANY_REQUESTS = 429;
    private static final int UNAVAILABLE = 503;
    private static final String USER_AGENT = "User-Agent";

    private final Client client;
    private final Settings settings;
    // the URL of the source, filled in, or null when the specification has none
    private final String source;
    private final Map<String, List<Value>> sourceHeaders;
    // the specification's parameters, which the source's headers read
    private final Map<String, Object> parameters;
    private final Map<String, List<String>> workerHeaders;
    private final Values values;
    private final RequestBodies bodies;
    private final QueryRunner queries;
    private final Logins logins;
    private final EngineEvents events;
    private final Shown shown;
    private final HostLimits limits;

    /**
     * What a dry run is told of each request: the rehearsal, the source's URL as it is shown, and which names are
     * secret in each function.
     *
     * @param rehearsal the rehearsal
     * @param source    the URL of the source, masked, or {@code null} when the specification has none
     * @param secrets   the secrets
     */
    record Shown(Rehearsal rehearsal, String source, Secrets secrets) {
    }

    RequestSender(Client client, Settings settings, String source, Map<String, List<Value>> sourceHeaders,
                  Map<String, Object> parameters, Map<String, List<String>> workerHeaders, Values values,
                  RequestBodies bodies, QueryRunner queries, Logins logins, EngineEvents events, Shown shown,
                  HostLimits limits) {
        this.client = client;
        this.settings = settings;
        this.source = source;
        this.sourceHeaders = sourceHeaders;
        this.parameters = parameters;
        this.workerHeaders = workerHeaders;
        this.values = values;
        this.bodies = bodies;
        this.queries = queries;
        this.logins = logins;
        this.events = events;
        this.shown = shown;
        this.limits = limits;
    }

    /**
     * Sends a request of a function.
     *
     * @param function  the function
     * @param variables its variables
     * @param retry     the {@code retry while} rule it follows, or {@code null}
     * @param toFile    whether the body goes to a temporary file, for an item stream
     * @return the answer, accepted
     */
    Fetched send(io.descoped.dc.api.model.Request function, Map<String, Object> variables, Retry retry,
                 boolean toFile) {
        Request request = null;
        try {
            Logins.Session session = function.login() == null ? null : logins.session(function.login(), this);
            request = request(function, variables, session);
            return fetch(function, request, session, variables, retry,
                    toFile && function.method() == Method.GET ? TempFileBodyHandler.ofFile() : null);
        } catch (RuntimeException e) {
            if (function.method() == Method.GET) {
                events.getFailed(request == null ? "" : Masking.url(request.url()), e);
            }
            throw e;
        }
    }

    /**
     * The kind of a request function, as its method: {@code Get}, {@code Post}, {@code Put} or {@code Delete}.
     *
     * @param function the function
     * @return the kind
     */
    static String kind(io.descoped.dc.api.model.Request function) {
        String method = function.method().name();
        return method.charAt(0) + method.substring(1).toLowerCase(Locale.ROOT);
    }

    /**
     * The request of a function, as it is sent: its method and body, its headers, its URL filled in. A dry run tells
     * it, unsent, with the headers of its login masked.
     *
     * @param function  the function
     * @param variables its variables
     * @return the request
     */
    Request request(io.descoped.dc.api.model.Request function, Map<String, Object> variables) {
        return request(function, variables, function.login() == null ? null : logins.session(function.login(), this));
    }

    // the request with the headers of a session of its login, or without
    private Request request(io.descoped.dc.api.model.Request function, Map<String, Object> variables,
                            Logins.Session session) {
        Request.Builder builder = Request.newRequestBuilder();
        switch (function.method()) {
            case GET -> builder.GET();
            case POST -> builder.POST(bodies.body(function.body(), variables, builder));
            case PUT -> builder.PUT(bodies.body(function.body(), variables, builder));
            case DELETE -> builder.DELETE();
        }
        headers(builder, variables, session, function.headers());
        builder.url(url(values.fill(function.url(), variables, "url")));
        Request request = builder.build();
        if (shown != null) {
            String url = Values.masked(function.url(), variables, shown.secrets().in(function.id())::isSecret, "url");
            shown.rehearsal().shown(request, url.startsWith("/") ? shown.source() + url : url);
        }
        return request;
    }

    // a URL that starts with '/' is relative to the source: the source's URL followed by it
    private String url(String filled) {
        if (!filled.startsWith("/")) {
            return filled;
        }
        if (source == null) {
            throw new IllegalArgumentException("The URL starts with /, which is relative to the source, and the"
                    + " specification has no source");
        }
        return source + filled;
    }

    // the attempts of the request; the file of an item stream is deleted when the request fails
    private Fetched fetch(io.descoped.dc.api.model.Request function, Request request, Logins.Session session,
                          Map<String, Object> variables, Retry retry, FileBodyHandler file) {
        Attempts attempts = null;
        long started = System.currentTimeMillis();
        Response response;
        try {
            Acceptance acceptance = new Acceptance(function.accept(), queries, settings.masking());
            attempts = new Attempts(function, request, session, acceptance, variables, retry, file);
            response = attempts.send();
        } catch (RuntimeException | Error e) {
            Fetched.delete(attempts == null ? file : attempts.file);
            throw e;
        }
        long duration = System.currentTimeMillis() - started;
        events.requestDone(kind(function), function.id(), Duration.ofMillis(duration));
        if (response == null) {
            Fetched.delete(attempts.file);
            // the failure of the last attempt is the cause, so the run's failure says why
            throw new IllegalStateException("No response received. An unhandled error occurred: "
                    + Masking.url(attempts.request.url()), attempts.lastFailure);
        }
        Masking masking = settings.masking();
        Request sent = attempts.request;
        return new Fetched(response, new HttpRequestInfo(CorrelationIds.create(), sent.url(), response.statusCode(),
                masking.headers(sent.headers()), masking.headers(response.headers()), duration), attempts.file);
    }

    // the source's headers, each a template the specification's parameters fill, or else the worker's, as given; then
    // the login's, filled in already; then the request's own, which the request's names fill; then dc's User-Agent,
    // when none of them sets one. A dry run tells the request without it: it shows what the text sends
    private void headers(Request.Builder builder, Map<String, Object> variables, Logins.Session session,
                         Map<String, List<Value>> own) {
        boolean userAgent;
        if (!sourceHeaders.isEmpty()) {
            fill(builder, parameters, sourceHeaders, "the source's headers");
            userAgent = setsUserAgent(sourceHeaders);
        } else {
            workerHeaders.forEach((name, values) -> values.forEach(value -> builder.header(name, value)));
            userAgent = setsUserAgent(workerHeaders);
        }
        if (session != null) {
            session.headers().forEach((name, values) -> values.forEach(value -> builder.header(name, value)));
            userAgent |= setsUserAgent(session.headers());
        }
        fill(builder, variables, own, "headers");
        if (!userAgent && !setsUserAgent(own) && shown == null) {
            builder.header(USER_AGENT, settings.userAgent());
        }
    }

    private static boolean setsUserAgent(Map<String, ?> headers) {
        return headers.keySet().stream().anyMatch(USER_AGENT::equalsIgnoreCase);
    }

    private void fill(Request.Builder builder, Map<String, Object> variables, Map<String, List<Value>> headers,
                      String field) {
        headers.forEach((name, written) -> written.forEach(value ->
                builder.header(name, values.fill(value, variables, field + "[" + name + "]"))));
    }

    // the attempts of one request
    private final class Attempts {
        private final io.descoped.dc.api.model.Request function;
        private final Acceptance acceptance;
        private final Map<String, Object> variables;
        private final Retry retry;
        // the request as last sent, and the session of its login it was sent with
        private Request request;
        private Logins.Session session;
        private boolean renewed;
        // a second 401, or a login that failed: no attempt is tried again
        private boolean noMoreAttempts;
        private FileBodyHandler file;
        private Exception lastFailure;
        // the attempt sent last, from 1, and whether another may follow it
        private int attempt;
        private boolean moreAttempts;
        // the wait a busy source asks for before the next attempt, or null for the nap
        private Duration busy;

        Attempts(io.descoped.dc.api.model.Request function, Request request, Logins.Session session,
                 Acceptance acceptance, Map<String, Object> variables, Retry retry, FileBodyHandler file) {
            this.function = function;
            this.request = request;
            this.session = session;
            this.acceptance = acceptance;
            this.variables = variables;
            this.retry = retry;
            this.file = file;
        }

        // null when every attempt failed; lastFailure then holds the last failure
        Response send() {
            int count = settings.retryCount();
            for (attempt = 1; attempt <= count; attempt++) {
                moreAttempts = attempt < count;
                busy = null;
                try {
                    return retry == null ? attempt(true) : whileTheRuleMatches();
                } catch (RuntimeException e) {
                    // an interrupted thread (the run is stopped or failed) does not try again, nor a request its
                    // login could not make good, nor one a busy source asks to wait too long for
                    if (Thread.currentThread().isInterrupted() || noMoreAttempts) {
                        throw e;
                    }
                    lastFailure = e;
                    failed(attempt, count);
                    if (LOG.isErrorEnabled()) {
                        LOG.error("Request error occurred - retrying {} of {}: {}", attempt, count,
                                Masking.url(request.url()));
                    }
                    // a busy source's wait is set only when another attempt follows; the nap follows every failure
                    if (busy != null) {
                        sleep(busy);
                    } else {
                        nap();
                    }
                }
            }
            return null;
        }

        // checks an answer; a 429 or a 503 the request does not take sets the wait before the next attempt first
        private void check(Response response) {
            int status = response.statusCode();
            if (moreAttempts && (status == TOO_MANY_REQUESTS || status == UNAVAILABLE) && !acceptance.takes(status)
                    && (retry == null || retry.status() != status)) {
                busy = busyWait(response, status);
            }
            acceptance.check(request, response, variables);
        }

        // as Retry-After says, bounded; else the back-off of the attempt
        private Duration busyWait(Response response, int status) {
            Duration told = RetryAfter.of(response.headers().asMap(), Instant.now());
            if (told != null && told.compareTo(settings.retryAfterMax()) > 0) {
                noMoreAttempts = true;
                RuntimeException refusal = null;
                try {
                    acceptance.check(request, response, variables);
                } catch (RuntimeException e) {
                    refusal = e;
                }
                throw new IllegalStateException("The source answered " + status + " and asks, with Retry-After,"
                        + " for a longer wait than data.collector.http.retry-after.max allows, so the request is"
                        + " not sent again: " + Masking.url(request.url()), refusal);
            }
            Duration wait = told != null ? told : backoff();
            if (LOG.isInfoEnabled()) {
                LOG.info("The source answered {}{}; attempt {} is sent in {} ms: {}", status,
                        told != null ? " with Retry-After" : "", attempt + 1, wait.toMillis(),
                        Masking.url(request.url()));
            }
            return wait;
        }

        // the first wait, doubled for each attempt before this one, at most the longest; then between half and all
        private Duration backoff() {
            Duration wait = settings.backoffFirst();
            for (int doubled = 1; doubled < attempt && wait.compareTo(settings.backoffMax()) < 0; doubled++) {
                wait = wait.multipliedBy(2);
            }
            long nanos = (wait.compareTo(settings.backoffMax()) > 0 ? settings.backoffMax() : wait).toNanos();
            return Duration.ofNanos(nanos / 2 + ThreadLocalRandom.current().nextLong(nanos - nanos / 2 + 1));
        }

        // tells that an attempt failed, and that it is tried again when attempts are left
        private void failed(int attempt, int count) {
            events.attemptFailed(kind(function), function.id(), attempt);
            if (attempt < count) {
                events.requestRetried(Masking.url(request.url()), attempt);
            }
        }

        // sent again after the rule's wait while the answer has the rule's status; then checked
        private Response whileTheRuleMatches() {
            Response response = attempt(false);
            while (response.statusCode() == retry.status()) {
                if (LOG.isInfoEnabled()) {
                    LOG.info("Retry in {} cause {} @ {}", retry.every(), Masking.body(response.body(), response.headers()),
                            Masking.url(request.url()));
                }
                sleep(retry.every());
                response = attempt(false);
            }
            check(response);
            return response;
        }

        // an answer, sent again once with the login renewed when it is a 401 the request does not take; checked
        private Response attempt(boolean check) {
            Response response = answer();
            if (isUnauthorized(response)) {
                if (renewed) {
                    noMoreAttempts = true;
                    check(response);
                }
                renewed = true;
                if (LOG.isInfoEnabled()) {
                    LOG.info("The login '{}' runs again after a 401 from {}", function.login(),
                            Masking.url(request.url()));
                }
                try {
                    session = logins.renew(function.login(), session, RequestSender.this);
                } catch (RuntimeException e) {
                    noMoreAttempts = true;
                    throw e;
                }
                request = request(function, variables, session);
                return attempt(check);
            }
            if (check) {
                check(response);
            }
            return response;
        }

        // a 401 to a request with a login, which neither its accept nor its retry takes, in a run
        private boolean isUnauthorized(Response response) {
            return response.statusCode() == UNAUTHORIZED && session != null && logins.renews()
                    && !acceptance.takes(UNAUTHORIZED) && (retry == null || retry.status() != UNAUTHORIZED);
        }

        // the failure of an attempt is the first one seen: the client's, as it completed the answer, or else the
        // wait's
        private Response answer() {
            try (HostLimits.Pass _ = limits.enter(request.url())) {
                return answerInPlace();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new ExecutionException(e);
            }
        }

        // the answer of an attempt that has its place among those the source allows at once
        private Response answerInPlace() {
            AtomicReference<Throwable> failure = new AtomicReference<>();
            CompletableFuture<Response> sent = file == null ? client.sendAsync(request) : client.sendAsync(request, handler());
            CompletableFuture<Response> answer = sent.exceptionally(throwable -> {
                failure.compareAndSet(null, throwable);
                throw unchecked(throwable);
            });
            try {
                return answer.get(settings.requestTimeout().toMillis(), TimeUnit.MILLISECONDS);
            } catch (Exception e) {
                failure.compareAndSet(null, e);
                if (e instanceof InterruptedException || e instanceof TimeoutException) {
                    // a request that is not waited for any more is aborted
                    sent.cancel(true);
                }
                if (e instanceof InterruptedException) {
                    Thread.currentThread().interrupt();
                }
                throw unchecked(failure.get());
            }
        }

        // a file receives one attempt's body: a later attempt writes the file again from the start
        private BodyHandler<?> handler() {
            if (!file.claim()) {
                file = file.restart();
                file.claim();
            }
            return file;
        }

        private static RuntimeException unchecked(Throwable throwable) {
            if (throwable instanceof RuntimeException runtimeException) {
                return runtimeException;
            }
            if (throwable instanceof Error error) {
                throw error;
            }
            return new ExecutionException(throwable);
        }

        private void nap() {
            try {
                Thread.sleep(settings.nap());
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }

        private void sleep(Duration wait) {
            try {
                Thread.sleep(wait);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new ExecutionException(e);
            }
        }
    }
}
