package io.descoped.dc.core.engine;

import io.descoped.dc.api.error.ExecutionException;
import io.descoped.dc.api.model.Login;
import io.descoped.dc.api.model.LoginRequest;
import io.descoped.dc.api.model.Method;
import io.descoped.dc.api.model.Next;
import io.descoped.dc.api.model.Request;
import io.descoped.dc.api.model.Value;
import io.descoped.dc.api.security.Masking;
import io.descoped.dc.core.value.ValueText;
import io.descoped.dc.core.value.Values;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.DateTimeException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.locks.ReentrantLock;

/**
 * The logins of a run ({@code auth}): each runs before the first request that uses it, once for the run, and the
 * headers it gives are shared by every request that uses it.
 * <p>
 * A login runs its requests in order, each sent as a request function's is ({@link RequestSender}), with the
 * specification's headers; a request sees the run's variables and the {@code next} values of the requests before it,
 * and its own {@code next} values are read from its response, each seeing those before it. Then the login's headers
 * are filled from them. Its {@code expires} gives how many seconds, from the start of the login, its headers hold; the
 * earliest of several wins. After that time the login runs again before the next request that uses it.
 * <p>
 * One at a time: a login has a lock, and a request that finds no headers, or headers that expired, takes it and runs
 * the login, unless another request ran it while it waited. A renewal ({@link #renew}, on a {@code 401}) runs the
 * login only when its headers are still those the refused request was sent with, so the requests that were refused
 * with the same headers wait for one login. A login that fails fails the request that ran it, which fails the run, and
 * every later request that needs it fails with the same cause, without running it again.
 * <p>
 * Its values are secret: the {@code next} values of a login are held here only, never in a function's variables, and
 * the names of its headers are masked wherever a run masks a secret header ({@link #headerNames}). In a dry run no
 * login runs: a request is made with each header of its login as {@link Masking#MASK}.
 */
final class Logins {

    private final Map<String, Login> logins = new LinkedHashMap<>();
    private final Map<String, Holder> holders = new LinkedHashMap<>();
    private final QueryRunner queries;
    private final Values values;
    private final boolean dry;
    private volatile Map<String, Object> runVariables = Map.of();

    /**
     * The logins of a run.
     *
     * @param logins      the specification's logins
     * @param queries     what reads a login's {@code next} values and its {@code expires}
     * @param values      what fills its headers
     * @param dry         whether the run is a dry run, which runs no login
     */
    Logins(List<Login> logins, QueryRunner queries, Values values, boolean dry) {
        logins.forEach(login -> {
            this.logins.put(login.id(), login);
            holders.put(login.id(), new Holder());
        });
        this.queries = queries;
        this.values = values;
        this.dry = dry;
    }

    /**
     * The names of the headers the logins give and those their requests fill from a value, which a run masks as it
     * masks a secret header.
     *
     * @param logins the logins
     * @return the names
     */
    static List<String> headerNames(List<Login> logins) {
        List<String> names = new ArrayList<>();
        logins.forEach(login -> {
            names.addAll(login.headers().keySet());
            // a login's own requests may send a value an earlier request of it gave, under any name: every header of
            // theirs that is filled from a value is masked, a header of plain text (a Content-Type) is not
            login.requests().forEach(request -> request.headers().forEach((name, values) -> {
                if (values.stream().anyMatch(Logins::filled)) {
                    names.add(name);
                }
            }));
        });
        return names;
    }

    // a value that is filled when the request is sent: a text with ${...} in it, a setting or a call
    private static boolean filled(Value value) {
        return !Values.names(value).isEmpty() || Values.readsSetting(value) || !Values.calls(value).isEmpty();
    }

    /**
     * Sets the run's variables, which a login sees: the specification's, evaluated, and the worker's.
     *
     * @param variables the variables
     */
    void runVariables(Map<String, Object> variables) {
        runVariables = Collections.unmodifiableMap(new LinkedHashMap<>(variables));
    }

    /**
     * Whether a request renews its login when it is answered {@code 401}: not in a dry run.
     *
     * @return {@code true} in a run
     */
    boolean renews() {
        return !dry;
    }

    /**
     * The headers of a login, running it first when it has not run or its headers expired.
     *
     * @param id     the login's id
     * @param sender what sends its requests
     * @return the session
     * @throws RuntimeException the failure of the login
     */
    Session session(String id, RequestSender sender) {
        if (dry) {
            return masked(logins.get(id));
        }
        Session current = holders.get(id).session;
        if (current != null && !current.expired()) {
            return current;
        }
        return run(id, sender, null);
    }

    /**
     * Runs a login again after a request sent with its headers was refused with {@code 401}, unless another request
     * renewed it since.
     *
     * @param id     the login's id
     * @param stale  the session the request was sent with
     * @param sender what sends its requests
     * @return the session to send the request with again
     * @throws RuntimeException the failure of the login
     */
    Session renew(String id, Session stale, RequestSender sender) {
        return run(id, sender, stale);
    }

    // under the login's lock: the session another request made while this one waited, or a new one
    private Session run(String id, RequestSender sender, Session stale) {
        Holder holder = holders.get(id);
        try {
            holder.lock.lockInterruptibly();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new ExecutionException(e);
        }
        try {
            if (holder.failure != null) {
                throw failed(id, holder.failure);
            }
            Session current = holder.session;
            boolean renewed = current != null && (stale == null || current.generation() != stale.generation());
            if (renewed && !current.expired()) {
                return current;
            }
            long generation = current == null ? 1 : current.generation() + 1;
            try {
                holder.session = login(logins.get(id), sender, generation);
            } catch (RuntimeException e) {
                if (!Thread.currentThread().isInterrupted()) {
                    holder.failure = e;
                }
                throw failed(id, e);
            }
            return holder.session;
        } finally {
            holder.lock.unlock();
        }
    }

    private static ExecutionException failed(String id, RuntimeException cause) {
        return new ExecutionException("The login '" + id + "' failed", cause);
    }

    // the requests of the login in order, then its headers
    private Session login(Login login, RequestSender sender, long generation) {
        Instant started = Instant.now();
        Map<String, Object> variables = new LinkedHashMap<>(runVariables);
        Instant expires = null;
        for (LoginRequest request : login.requests()) {
            Request function = new Request(login.id(), List.of(), request.method(), request.url(), null,
                    request.signer(), null, request.headers(), request.body(), request.retry(), request.accept(),
                    List.of());
            Fetched fetched = sender.sendForLogin(function, variables,
                    request.method() == Method.GET ? request.retry() : null);
            byte[] body = fetched.body();
            Doc document = Doc.of(body);
            for (Next next : request.next()) {
                variables.put(next.name(), queries.next(next, "the login '" + login.id() + "'", document, body,
                        variables));
            }
            if (request.expires() != null) {
                Instant at = at(started, seconds(queries.value(request.expires(), document, body, variables),
                        login.id()));
                if (at != null) {
                    expires = expires == null || at.isBefore(expires) ? at : expires;
                }
            }
        }
        Map<String, List<String>> headers = new LinkedHashMap<>();
        login.headers().forEach((name, written) -> written.forEach(value -> headers
                .computeIfAbsent(name, _ -> new ArrayList<>())
                .add(values.fill(value, variables, "headers[" + name + "]"))));
        return new Session(generation, unmodifiable(headers), expires);
    }

    // a number of seconds, whole or not, that is not negative, or null when it is too many to count (the headers
    // then hold for the run); the value itself is never in the message
    private static Duration seconds(Object value, String id) {
        String text = ValueText.of(value);
        BigDecimal seconds;
        try {
            // an expires that found nothing is no number either
            seconds = new BigDecimal(text == null ? "" : text.trim());
        } catch (RuntimeException _) {
            throw new ExecutionException("The expires of the login '" + id + "' is not a number of seconds");
        }
        if (seconds.signum() < 0) {
            throw new ExecutionException("The expires of the login '" + id + "' is a negative number of seconds");
        }
        try {
            return Duration.ofMillis(seconds.movePointRight(3).setScale(0, RoundingMode.CEILING).longValueExact());
        } catch (ArithmeticException _) {
            return null;
        }
    }

    // when headers that hold for the given time expire; null, holding for the run, when a time is too long to count
    private static Instant at(Instant started, Duration holds) {
        if (holds == null) {
            return null;
        }
        try {
            return started.plus(holds);
        } catch (DateTimeException | ArithmeticException _) {
            return null;
        }
    }

    // a dry run's session: each header of the login masked, never expiring
    private static Session masked(Login login) {
        Map<String, List<String>> headers = new LinkedHashMap<>();
        login.headers().forEach((name, values) -> headers.put(name,
                values.stream().map(_ -> Masking.MASK).toList()));
        return new Session(0, unmodifiable(headers), null);
    }

    private static Map<String, List<String>> unmodifiable(Map<String, List<String>> headers) {
        Map<String, List<String>> copy = new LinkedHashMap<>();
        headers.forEach((name, values) -> copy.put(name, List.copyOf(values)));
        return Collections.unmodifiableMap(copy);
    }

    /**
     * What a login gave: its headers, filled in, until they expire.
     *
     * @param generation which run of the login gave it, from 1; 0 in a dry run
     * @param headers    the headers, by name
     * @param expires    when they expire, or {@code null} when they hold for the run
     */
    record Session(long generation, Map<String, List<String>> headers, Instant expires) {

        /**
         * Whether the headers have expired.
         *
         * @return {@code true} when they have
         */
        boolean expired() {
            return expires != null && !Instant.now().isBefore(expires);
        }

        /**
         * Shows the generation and the names of the headers, never their values.
         *
         * @return the text
         */
        @Override
        public String toString() {
            return "Session[generation=" + generation + ", headers=" + headers.keySet() + ", expires=" + expires + "]";
        }
    }

    // the session of a login, its lock, and its failure
    private static final class Holder {
        private final ReentrantLock lock = new ReentrantLock();
        private volatile Session session;
        private RuntimeException failure;
    }
}
