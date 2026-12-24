package io.descoped.dc.server.specification;

import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.descoped.dc.server.JsonAnswers;
import io.undertow.server.HttpServerExchange;
import io.undertow.util.Headers;
import io.undertow.util.HttpString;
import io.undertow.util.StatusCodes;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import java.util.Optional;

/**
 * The answers of the stored specifications ({@link StoredSpecifications}): their list, and one of them read, written
 * and deleted.
 */
final class StoredSpecificationHandler {

    private static final Logger LOG = LoggerFactory.getLogger(StoredSpecificationHandler.class);
    // the date of HTTP (RFC 9110), with a day of two digits
    private static final DateTimeFormatter HTTP_DATE = DateTimeFormatter
            .ofPattern("EEE, dd MMM yyyy HH:mm:ss 'GMT'", Locale.ROOT).withZone(ZoneOffset.UTC);
    private static final String NONE = "No specification is stored under this name";

    private final StoredSpecifications specifications;
    private final int maxBodyBytes;

    StoredSpecificationHandler(StoredSpecifications specifications, int maxBodyBytes) {
        this.specifications = specifications;
        this.maxBodyBytes = maxBodyBytes;
    }

    void list(HttpServerExchange exchange) {
        if (refusedWithoutFolder(exchange)) {
            return;
        }
        answering(exchange, () -> {
            ObjectNode answer = JsonAnswers.object();
            ArrayNode entries = answer.putArray("specifications");
            specifications.list().forEach(entry -> put(entries.addObject(), entry));
            JsonAnswers.send(exchange, StatusCodes.OK, answer);
        });
    }

    // GET, PUT and DELETE of one name; the method is one of the three
    void one(HttpServerExchange exchange, String method, String name) {
        if (refusedWithoutFolder(exchange)) {
            return;
        }
        if (!StoredSpecifications.isName(name)) {
            JsonAnswers.message(exchange, StatusCodes.BAD_REQUEST, "The name of a stored specification is an ASCII"
                    + " letter or digit, then letters, digits, '.', '_' and '-', at most 100 characters, not ending in"
                    + " '.', and not validate, dry-run, draft, format or probe");
            return;
        }
        switch (method) {
            case "PUT" -> SpecificationBody.receiveBytes(exchange, maxBodyBytes,
                    (received, body) -> answering(received, () -> write(received, name, body)));
            case "DELETE" -> answering(exchange, () -> delete(exchange, name));
            default -> answering(exchange, () -> read(exchange, name));
        }
    }

    private void read(HttpServerExchange exchange, String name) {
        Optional<StoredSpecifications.Stored> stored = specifications.read(name);
        if (stored.isEmpty()) {
            JsonAnswers.message(exchange, StatusCodes.NOT_FOUND, NONE);
            return;
        }
        StoredSpecifications.Entry entry = stored.get().entry();
        exchange.setStatusCode(StatusCodes.OK);
        exchange.getResponseHeaders().put(Headers.CONTENT_TYPE, "text/plain; charset=utf-8");
        exchange.getResponseHeaders().put(Headers.ETAG, entry.etag());
        exchange.getResponseHeaders().put(Headers.LAST_MODIFIED, httpDate(entry.modified()));
        exchange.getResponseSender().send(ByteBuffer.wrap(stored.get().text()));
    }

    private void write(HttpServerExchange exchange, String name, byte[] body) {
        String ifMatch = header(exchange, Headers.IF_MATCH);
        String ifNoneMatch = header(exchange, Headers.IF_NONE_MATCH);
        Optional<StoredSpecifications.Entry> written = specifications.write(name, body, ifMatch, ifNoneMatch);
        if (written.isEmpty()) {
            JsonAnswers.message(exchange, StatusCodes.PRECONDITION_FAILED, ifNoneMatch == null
                    ? "The stored specification differs from the one If-Match names"
                    : "The stored specification does not meet the precondition of If-None-Match");
            return;
        }
        ObjectNode answer = JsonAnswers.object();
        put(answer, written.get());
        exchange.getResponseHeaders().put(Headers.ETAG, written.get().etag());
        JsonAnswers.send(exchange, StatusCodes.OK, answer);
    }

    private static String header(HttpServerExchange exchange, HttpString name) {
        return exchange.getRequestHeaders().contains(name)
                ? String.join(",", exchange.getRequestHeaders().get(name)) : null;
    }

    private void delete(HttpServerExchange exchange, String name) {
        if (!specifications.delete(name)) {
            JsonAnswers.message(exchange, StatusCodes.NOT_FOUND, NONE);
            return;
        }
        exchange.setStatusCode(StatusCodes.NO_CONTENT);
        exchange.endExchange();
    }

    private boolean refusedWithoutFolder(HttpServerExchange exchange) {
        if (specifications.isConfigured()) {
            return false;
        }
        JsonAnswers.message(exchange, StatusCodes.NOT_FOUND, "No specifications are stored: "
                + StoredSpecifications.DIRECTORY + " is not set");
        return true;
    }

    // a failure of the files is told by its class alone, whose message may show a path of the server
    private static void answering(HttpServerExchange exchange, Runnable answer) {
        try {
            answer.run();
        } catch (UncheckedIOException e) {
            String failure = e.getCause().getClass().getName();
            LOG.warn("The stored specifications cannot be read or written: {}", failure);
            JsonAnswers.message(exchange, StatusCodes.INTERNAL_SERVER_ERROR,
                    "The stored specifications cannot be read or written: " + failure);
        }
    }

    private static String httpDate(Instant instant) {
        return HTTP_DATE.format(instant);
    }

    private static void put(ObjectNode object, StoredSpecifications.Entry entry) {
        object.put("name", entry.name());
        object.put("bytes", entry.bytes());
        object.put("modified", entry.modified().toString());
        object.put("etag", entry.etag());
    }
}
