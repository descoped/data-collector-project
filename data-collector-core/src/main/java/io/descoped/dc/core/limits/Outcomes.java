package io.descoped.dc.core.limits;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.concurrent.TimeoutException;

/**
 * The one place that decides what an attempt's answer was for the limiter ({@link Outcome}), from plain values: its
 * status, its headers, its content type, its first bytes and its size, what the request accepts, and how the text of
 * the run says the host speaks ({@link Signals}). Never from its URL.
 * <ul>
 * <li>{@link Outcome#BLOCKED}: a {@code cf-mitigated} header, whatever the status; a status the text says is a block
 * ({@code blocked when status}); an answer 2xx that is HTML (by its {@code Content-Type}, or by its first bytes) to a
 * request whose {@code Accept} takes only JSON or XML; or an answer 2xx, but a 204 or a 205, which has no body,
 * smaller than the text says content is ({@code blocked when body under});</li>
 * <li>{@link Outcome#OK}: 2xx, 3xx, 404 and 410, and a fetch without a status;</li>
 * <li>{@link Outcome#BUSY_TOLD}: 429, 503 and a status the text says is busy ({@code busy when status}) with a
 * {@code Retry-After} of seconds or a date; {@link Outcome#BUSY}: those without one, 500, 502 and 504, and an attempt
 * that timed out or whose connection failed (refused, reset, closed);</li>
 * <li>{@link Outcome#REFUSED}: 401 and 403, but a 401 that renews the request's login, which is the login's expiry,
 * not the host's word on dc ({@link Outcome#OTHER});</li>
 * <li>{@link Outcome#OTHER}: every other status, and a failure that is not the host's.</li>
 * </ul>
 * A status the request's {@code accept} takes is still of its kind: an accepted 404 is {@code OK}, an accepted 429
 * {@code BUSY_TOLD}.
 */
public final class Outcomes {

    // the start of what an answer's kind says of its status
    private static final String STATUS = "status ";
    private static final String RETRY_AFTER = " with Retry-After";
    // the first bytes read for an HTML page; a page starts with its doctype or its html element
    private static final int FIRST_BYTES = 512;

    private Outcomes() {
    }

    /**
     * The kind of an answer.
     *
     * @param status       its status, or empty for a fetch without one
     * @param headers      its headers
     * @param contentType  its content type, or {@code null} when it has none
     * @param firstBytes   its first bytes, or more; empty when it has no body
     * @param size         the size of its body, in bytes
     * @param accepts      the values of the request's {@code Accept} header, empty when it sent none
     * @param renewsLogin  whether a 401 of it renews the request's login
     * @param signals      how the run's text says the host speaks
     * @param now          the time a {@code Retry-After} date is counted from
     * @return the answer
     */
    public static Answer of(OptionalInt status, Map<String, List<String>> headers, String contentType,
                            byte[] firstBytes, long size, List<String> accepts, boolean renewsLogin, Signals signals,
                            Instant now) {
        if (has(headers, "cf-mitigated")) {
            return Answer.of(Outcome.BLOCKED, "a cf-mitigated header");
        }
        if (status.isEmpty()) {
            return Answer.of(Outcome.OK, "a fetch without a status");
        }
        int code = status.getAsInt();
        if (signals.blocked().contains(code)) {
            return Answer.of(Outcome.BLOCKED, STATUS + code + ", which the text says is a block");
        }
        if (signals.busy().contains(code)) {
            return busy(code, headers, now, ", which the text says is busy");
        }
        if (code >= 200 && code < 300 && acceptsOnlyJsonOrXml(accepts) && isHtml(contentType, firstBytes)) {
            return Answer.of(Outcome.BLOCKED, "HTML to a request that accepts only JSON or XML");
        }
        if (code >= 200 && code < 300 && code != 204 && code != 205 && size < signals.blockedUnderBytes()) {
            return Answer.of(Outcome.BLOCKED, "an answer " + code + " smaller than the text says content is");
        }
        return switch (code) {
            case 429, 503 -> busy(code, headers, now, "");
            case 500, 502, 504 -> Answer.of(Outcome.BUSY, STATUS + code);
            case 401 -> renewsLogin ? Answer.of(Outcome.OTHER, "status 401, which renews the login")
                    : Answer.of(Outcome.REFUSED, "status 401");
            case 403 -> Answer.of(Outcome.REFUSED, "status 403");
            case 404, 410 -> Answer.of(Outcome.OK, STATUS + code);
            default -> Answer.of(code >= 200 && code < 400 ? Outcome.OK : Outcome.OTHER, STATUS + code);
        };
    }

    // busy, told with a Retry-After or not
    private static Answer busy(int code, Map<String, List<String>> headers, Instant now, String said) {
        Duration told = RetryAfter.of(headers, now);
        return told == null ? Answer.of(Outcome.BUSY, STATUS + code + said)
                : new Answer(Outcome.BUSY_TOLD, Optional.of(told), STATUS + code + said + RETRY_AFTER);
    }

    /**
     * The kind of an attempt that got no answer.
     *
     * @param failure what the attempt threw
     * @return {@link Outcome#BUSY} for a timeout or a failed connection, else {@link Outcome#OTHER}
     */
    public static Answer ofFailure(Throwable failure) {
        for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
            if (cause instanceof TimeoutException || cause instanceof IOException) {
                return Answer.of(Outcome.BUSY, "a timeout or a failed connection");
            }
        }
        return Answer.of(Outcome.OTHER, "a failure that is not the host's");
    }

    // whether every media type the request accepts is JSON or XML; a request that sent no Accept takes anything
    static boolean acceptsOnlyJsonOrXml(List<String> accepts) {
        boolean any = false;
        for (String value : accepts) {
            for (String range : value.split(",")) {
                String type = range.split(";", 2)[0].strip().toLowerCase(Locale.ROOT);
                if (type.isEmpty()) {
                    continue;
                }
                if (!isJsonOrXml(type)) {
                    return false;
                }
                any = true;
            }
        }
        return any;
    }

    private static boolean isJsonOrXml(String type) {
        return type.equals("application/json") || type.endsWith("+json") || type.equals("application/x-ndjson")
                || type.equals("application/xml") || type.equals("text/xml") || type.endsWith("+xml");
    }

    // HTML by its content type, or by its first bytes: a doctype or an html element after a byte-order mark and white
    // space
    static boolean isHtml(String contentType, byte[] firstBytes) {
        if (contentType != null) {
            String type = contentType.split(";", 2)[0].strip().toLowerCase(Locale.ROOT);
            if (type.equals("text/html") || type.equals("application/xhtml+xml")) {
                return true;
            }
        }
        String start = new String(firstBytes, 0, Math.min(firstBytes.length, FIRST_BYTES), StandardCharsets.UTF_8)
                .replace("\uFEFF", "").stripLeading().toLowerCase(Locale.ROOT);
        return start.startsWith("<!doctype html") || start.startsWith("<html");
    }

    private static boolean has(Map<String, List<String>> headers, String name) {
        return headers.keySet().stream().anyMatch(name::equalsIgnoreCase);
    }
}
