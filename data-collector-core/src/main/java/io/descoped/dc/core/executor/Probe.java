package io.descoped.dc.core.executor;

import io.descoped.dc.api.fetch.FetchInfo;
import io.descoped.dc.api.model.Function;
import io.descoped.dc.api.model.Login;
import io.descoped.dc.api.model.Specification;
import io.descoped.dc.api.model.api.Feed;
import io.descoped.dc.api.model.api.Request;
import io.descoped.dc.api.model.auth.JourneyLogin;
import io.descoped.dc.api.model.auth.OAuthGrant;
import io.descoped.dc.api.model.auth.OAuthLogin;
import io.descoped.dc.api.model.connector.Connector;
import io.descoped.dc.api.model.crawl.Crawl;
import io.descoped.dc.api.model.journey.Journey;
import io.descoped.dc.core.crawl.CrawlLoop;
import io.descoped.dc.core.engine.Fetched;
import io.descoped.dc.core.engine.PlugInFailure;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * The probe of one function: the one request of a request function, of the first page of a feed, or of one entry of a
 * crawl, sent to the
 * source as a run sends it, to see what the source answers before the steps that read the answer are written
 * ({@link Worker.WorkerBuilder#probe}). It is the opposite half of a {@linkplain DryRun dry run}, which sends nothing
 * and tries the steps on a saved answer: the answer a probe gives is one to save and try them on.
 * <p>
 * What it shares with a run: the check of the model, the values of the parameters, every secret, key and credential
 * checked against what the operator bound it to, the function's login, the host limiter, the address guard and the
 * redirects. What it differs in:
 * <ul>
 *     <li>One request, one attempt: an attempt that fails is not tried again, and a {@code retry while} is not
 *     followed, so the answer it would wait out is given as it is. (A login's requests, a feed's start request and
 *     the redirects are sent besides, as the request needs them, and so are a crawl's {@code robots.txt} and, when it
 *     names a fetcher, its {@code HEAD}: what robots.txt disallows is not fetched.)</li>
 *     <li>No step runs, nothing is stored, and no topic is opened or written to.</li>
 *     <li>The body is read into memory whole, also where a run streams it to a file, so an answer above the most a
 *     run reads into memory fails ({@code response.too-large}).</li>
 * </ul>
 * A crawl's entry is its URL, or the one of the argument {@code url}, which is in the crawl's scope; its sitemaps are
 * not read and its links not followed.
 * <p>
 * It refuses ({@link ProbeRefusedException}) a journey and a connector, whose first answer is not one request's, a
 * function whose login a journey gives its session, since a probe runs no journey, an argument missing for a parameter of the function, and an argument the function does not take.
 * <p>
 * The result shows the request and the answer as a manifest of the stream does: the URLs as dc shows them, and the
 * headers masked where their names are secret. The body is the source's, as a run would store it.
 */
public final class Probe {

    private Probe() {
    }

    /**
     * The request the probe sent.
     *
     * @param method  the method
     * @param url     the URL, as dc shows it
     * @param headers the headers sent, masked, by name
     */
    public record Sent(String method, String url, Map<String, List<String>> headers) {

        /**
         * Creates it, with a copy of its headers.
         */
        public Sent {
            headers = copy(headers);
        }
    }

    /**
     * The answer of the source.
     *
     * @param status      the status, or {@code null} for a fetch without one
     * @param finalUrl    the URL the answer is from, at the end of its redirects, as dc shows it
     * @param redirects   the redirects dc followed
     * @param headers     the headers given, masked, by name
     * @param contentType the content type of the body, or {@code null}
     * @param body        the body, decoded as a run decodes it
     */
    public record Answer(Integer status, String finalUrl, int redirects, Map<String, List<String>> headers,
                         String contentType, byte[] body) {

        /**
         * Creates it, with copies of its headers and body.
         *
         * @throws NullPointerException if the headers or the body are {@code null}
         */
        public Answer {
            headers = copy(headers);
            body = Objects.requireNonNull(body, "body").clone();
        }

        /**
         * The body, a copy.
         *
         * @return the body
         */
        @Override
        public byte[] body() {
            return body.clone();
        }

        // equal on the body's bytes, as on the other components
        @Override
        public boolean equals(Object other) {
            return other instanceof Answer(var otherStatus, var otherUrl, int otherRedirects, var otherHeaders,
                                           var otherType, var otherBody)
                    && Objects.equals(status, otherStatus) && Objects.equals(finalUrl, otherUrl)
                    && redirects == otherRedirects && headers.equals(otherHeaders)
                    && Objects.equals(contentType, otherType) && Arrays.equals(body, otherBody);
        }

        @Override
        public int hashCode() {
            return 31 * Objects.hash(status, finalUrl, redirects, headers, contentType) + Arrays.hashCode(body);
        }

        // the body's size, never the body
        @Override
        public String toString() {
            return "Answer[status=" + status + ", contentType=" + contentType + ", body=" + body.length + " bytes]";
        }
    }

    /**
     * What a probe gave.
     *
     * @param function the id of the function
     * @param request  the request sent, or {@code null} when it failed before an answer
     * @param answer   the answer, or {@code null} when there is none
     * @param failure  the failure that kept the probe from an answer: its class and those of its causes, each with its
     *                 message where dc wrote it, or {@code null}
     */
    public record Result(String function, Sent request, Answer answer, String failure) {
    }

    // what a probe cannot do, said before anything is built or sent
    static void refuse(Specification model, String id, Map<String, ?> arguments) {
        Function function = model.functions().get(id);
        String login = switch (function) {
            case null -> throw new ProbeRefusedException("The specification has no function '" + id + "'");
            case Journey _ -> throw new ProbeRefusedException("The function '" + id + "' is a journey, whose response"
                    + " is the end of several steps: a probe sends one request");
            case Connector _ -> throw new ProbeRefusedException("The function '" + id + "' is of a connector, which"
                    + " walks its source by itself: a probe sends one request of a specification");
            case Request request -> request.login();
            case Feed feed -> feed.login();
            case Crawl crawl -> crawl.login();
        };
        String journey = model.logins().stream().filter(each -> each.id().equals(login)).map(Probe::journeyOf)
                .filter(Objects::nonNull).findFirst().orElse(null);
        if (journey != null) {
            throw new ProbeRefusedException("The login '" + login + "' of the function '" + id + "' gets its session from"
                    + " the journey '" + journey + "': a probe runs no journey");
        }
        List<String> takes = new ArrayList<>(function.parameters());
        if (function instanceof Feed feed) {
            takes.add(feed.start().name());
        }
        if (function instanceof Crawl) {
            takes.add(CrawlLoop.URL_ARGUMENT);
        }
        Set<String> given = arguments.keySet();
        for (String name : function.parameters()) {
            if (!given.contains(name)) {
                throw new ProbeRefusedException("The function '" + id + "' takes the parameter " + name
                        + ", and no argument provides it");
            }
        }
        for (String name : given) {
            if (!takes.contains(name)) {
                throw new ProbeRefusedException("The function '" + id + "' takes no parameter " + name
                        + (takes.isEmpty() ? ": it takes none" : ": it takes " + String.join(", ", takes)));
            }
        }
    }

    // the id of the journey a login gets its session from, or null when it runs by itself
    private static String journeyOf(Login login) {
        return switch (login) {
            case JourneyLogin from -> from.journey();
            case OAuthLogin oauth when oauth.grant() == OAuthGrant.AUTHORIZATION_CODE -> oauth.journey();
            default -> null;
        };
    }

    // the result of an answer: what its manifest would say of the request and the answer, and the body
    static Result answered(String function, String method, Fetched fetched) {
        FetchInfo info = fetched.info();
        Integer status = info.status().isPresent() ? Integer.valueOf(info.status().getAsInt()) : null;
        return new Result(function, new Sent(method, fetched.shown().url(), info.requestHeaders()),
                new Answer(status, fetched.shown().finalUrl(), info.redirects(), info.responseHeaders(),
                        info.contentType(), fetched.body()), null);
    }

    // the result of a failure: the class of the failure and of each cause, with the message where dc wrote it; a message
    // of the JDK, a library or a plug-in may hold a value of the request, such as a URL with its query
    static Result failed(String function, RuntimeException failure) {
        List<String> messages = new ArrayList<>();
        for (Throwable cause = failure; cause != null && messages.size() < 8; cause = cause.getCause()) {
            String message = PlugInFailure.dcs(cause) ? cause.getMessage() : null;
            messages.add(cause.getClass().getSimpleName() + (message == null ? "" : ": " + message));
        }
        return new Result(function, null, null, String.join("\ncaused by ", messages));
    }

    private static Map<String, List<String>> copy(Map<String, List<String>> headers) {
        Map<String, List<String>> copy = new LinkedHashMap<>();
        Objects.requireNonNull(headers, "headers").forEach((name, values) -> copy.put(name, List.copyOf(values)));
        return Collections.unmodifiableMap(copy);
    }
}
