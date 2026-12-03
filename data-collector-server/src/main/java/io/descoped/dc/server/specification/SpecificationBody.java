package io.descoped.dc.server.specification;

import com.fasterxml.jackson.core.JsonLocation;
import com.fasterxml.jackson.core.exc.StreamReadException;
import io.descoped.dc.api.Specification;
import io.descoped.dc.api.plan.Diagnostic;
import io.undertow.server.HttpHandler;
import io.undertow.server.HttpServerExchange;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.function.BiConsumer;

/**
 * A specification sent as the body of a request: received off the I/O thread, and read into a {@link Specification}.
 */
public final class SpecificationBody {

    /**
     * The code of the diagnostic of a body that is not a readable specification.
     */
    public static final String UNREADABLE = "specification.unreadable";
    /**
     * The code of the diagnostic of a specification without an id.
     */
    public static final String NO_ID = "specification.no-id";
    /**
     * The code of the diagnostic of a specification whose context sets no topic.
     */
    public static final String NO_TOPIC = "specification.no-topic";

    private SpecificationBody() {
    }

    /**
     * Receives the whole body, as UTF-8 whatever the request says, and hands it to the handler on a worker thread.
     * Undertow reads a body without a charset as ISO-8859-1, and calls back on the connection's I/O thread when the
     * body was not all there at the first read; reading, compiling and building a worker may block, so the handler
     * never runs there.
     *
     * @param exchange the exchange
     * @param handler  gets the exchange and the body
     */
    public static void receive(HttpServerExchange exchange, BiConsumer<HttpServerExchange, String> handler) {
        exchange.getRequestReceiver().receiveFullString((received, body) -> {
            if (received.isInIoThread()) {
                received.dispatch((HttpHandler) dispatched -> handler.accept(dispatched, body));
                return;
            }
            handler.accept(received, body);
        }, StandardCharsets.UTF_8);
    }

    /**
     * Reads a specification from JSON or YAML, and builds it.
     *
     * @param body the body
     * @return the specification
     * @throws RefusedSpecificationException with one diagnostic, {@value #UNREADABLE}, when the body is empty, does
     *                                       not parse, or is not a specification the builder can build
     */
    public static Specification read(String body) {
        if (body == null || body.isBlank()) {
            throw unreadable("The body is empty");
        }
        try {
            return Specification.deserialize(body).end();
        } catch (RuntimeException e) {
            throw unreadable(describe(e));
        }
    }

    /**
     * What the server needs of a specification before it can be a task and the specification does not have: an id
     * ({@value #NO_ID}; a missing, {@code null} or empty one) and a topic ({@value #NO_TOPIC}). A specification read
     * from JSON may leave either out.
     *
     * @param specification the specification
     * @return one diagnostic for each that is missing, the id first; none when it has both
     */
    public static List<Diagnostic> missing(Specification specification) {
        List<Diagnostic> missing = new ArrayList<>();
        if (specification.id() == null || specification.id().isEmpty()) {
            missing.add(Diagnostic.error(NO_ID, null, null, "The specification has no id"));
        }
        try {
            specification.flowContext().topic();
        } catch (IllegalStateException e) {
            // the message says that no topic is set; it holds nothing of the specification
            missing.add(Diagnostic.error(NO_TOPIC, null, null, e.getMessage()));
        }
        return missing;
    }

    // the kind of problem, and where the parser found it, never the reader's message: a message of the YAML parser
    // quotes the lines around the problem, and one of the reader may name a value, while the body may hold a
    // credential (a header value, a body text)
    private static String describe(RuntimeException e) {
        if (e.getCause() instanceof StreamReadException syntax) {
            return "The body does not parse as JSON or YAML" + at(syntax.getLocation());
        }
        return "The body is not a specification: a node has no type or one that is not known, misses a property it"
                + " needs, or has a property of the wrong kind";
    }

    private static String at(JsonLocation location) {
        if (location == null || location.getLineNr() < 1) {
            return "";
        }
        return ", at line " + location.getLineNr() + ", column " + location.getColumnNr();
    }

    // the diagnostic has no address and no field: the body was not read far enough to have them
    private static RefusedSpecificationException unreadable(String message) {
        return new RefusedSpecificationException(Diagnostic.error(UNREADABLE, null, null, message));
    }
}
