package io.descoped.dc.server.specification;

import io.descoped.config.DynamicConfiguration;
import io.descoped.dc.api.plan.Diagnostic;
import io.descoped.dc.core.executor.SpecificationCheck;
import io.descoped.dc.dsl.model.ReadResult;
import io.descoped.dc.dsl.model.SpecificationReader;
import io.undertow.io.Receiver;
import io.undertow.server.HttpHandler;
import io.undertow.server.HttpServerExchange;
import io.undertow.util.Headers;
import io.undertow.util.StatusCodes;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.function.BiConsumer;

/**
 * A specification sent as the body of a request, or given as a file, as the text of the specification language:
 * received off the I/O thread, read into the model and checked.
 */
public final class SpecificationBody {

    private static final Logger LOG = LoggerFactory.getLogger(SpecificationBody.class);

    /**
     * The name a body is read under: the file of the origin of its diagnostics.
     */
    public static final String BODY = "body";

    /**
     * The code of the diagnostic of a text that is empty or holds only white space.
     */
    public static final String EMPTY = "specification.empty";

    // of a body larger than the server reads, the most bytes it discards for its client to read the 413
    private static final long MAX_DISCARDED_BYTES = 64L * 1024 * 1024;

    private SpecificationBody() {
    }

    /**
     * The setting of the largest body the server reads for a specification, in bytes.
     */
    public static final String MAX_BODY_BYTES = "data.collector.server.max-body-bytes";

    /**
     * The largest body the server reads for a specification when {@value #MAX_BODY_BYTES} is not set: 16 MiB.
     */
    public static final int DEFAULT_MAX_BODY_BYTES = 16 * 1024 * 1024;

    /**
     * The largest body the server reads for a specification: {@value #MAX_BODY_BYTES}, or
     * {@value #DEFAULT_MAX_BODY_BYTES}.
     *
     * @param configuration the server's configuration
     * @return the most bytes of a body
     * @throws IllegalStateException if the setting is not a whole number from 1 to 2147483647; the message names the
     *                               setting, never its value
     */
    public static int maxBodyBytes(DynamicConfiguration configuration) {
        String value = configuration.asMap().get(MAX_BODY_BYTES);
        if (value == null) {
            return DEFAULT_MAX_BODY_BYTES;
        }
        try {
            int bytes = Integer.parseInt(value);
            if (bytes > 0) {
                return bytes;
            }
        } catch (NumberFormatException _) {
            // as below
        }
        throw new IllegalStateException(MAX_BODY_BYTES + " is not a whole number from 1 to 2147483647");
    }

    /**
     * Receives the whole body, as UTF-8 whatever the request says, and hands it to the handler on a worker thread.
     * Undertow reads a body without a charset as ISO-8859-1, and calls back on the connection's I/O thread when the
     * body was not all there at the first read; reading, checking and building a worker may block, so the handler
     * never runs there. A body larger than {@code maxBytes} is not kept: the answer is 413, with a message that shows
     * nothing of the body, and the handler is not called.
     *
     * @param exchange the exchange
     * @param maxBytes the most bytes of the body ({@link #maxBodyBytes})
     * @param handler  gets the exchange and the body
     */
    public static void receive(HttpServerExchange exchange, int maxBytes, BiConsumer<HttpServerExchange, String> handler) {
        Receiver receiver = receiver(exchange, maxBytes);
        receiver.receiveFullString((received, body) -> {
            if (received.isInIoThread()) {
                received.dispatch((HttpHandler) dispatched -> handler.accept(dispatched, body));
                return;
            }
            handler.accept(received, body);
        }, SpecificationBody::notRead, StandardCharsets.UTF_8);
    }

    /**
     * Receives the whole body as bytes and hands it to the handler on a worker thread, as {@link #receive} does; a
     * body larger than {@code maxBytes} is answered 413.
     *
     * @param exchange the exchange
     * @param maxBytes the most bytes of the body ({@link #maxBodyBytes})
     * @param handler  gets the exchange and the body
     */
    public static void receiveBytes(HttpServerExchange exchange, int maxBytes,
                                    BiConsumer<HttpServerExchange, byte[]> handler) {
        Receiver receiver = receiver(exchange, maxBytes);
        receiver.receiveFullBytes((received, body) -> {
            if (received.isInIoThread()) {
                received.dispatch((HttpHandler) dispatched -> handler.accept(dispatched, body));
                return;
            }
            handler.accept(received, body);
        }, SpecificationBody::notRead);
    }

    // the most read of a body here is maxBytes. Undertow has a limit of its own, 2 MiB, above which it closes the
    // connection: it is raised past maxBytes, so that the rest of a body too large is discarded after the answer. A
    // connection closed while its client still sends is reset, and the client may lose the 413
    private static Receiver receiver(HttpServerExchange exchange, int maxBytes) {
        exchange.setMaxEntitySize((long) maxBytes + MAX_DISCARDED_BYTES);
        Receiver receiver = exchange.getRequestReceiver();
        receiver.setMaxBufferSize(maxBytes);
        return receiver;
    }

    // a body too large is 413. The exchange stays persistent, since Undertow closes the connection of one that is not
    // without discarding the rest of its body. Any other failure to read it ends the exchange with 500, as Undertow's
    // own callback does, and logs the failure's class only
    private static void notRead(HttpServerExchange exchange, IOException e) {
        if (e instanceof Receiver.RequestToLargeException) {
            exchange.setStatusCode(StatusCodes.REQUEST_ENTITY_TOO_LARGE);
            exchange.getResponseHeaders().put(Headers.CONTENT_TYPE, "application/json");
            exchange.getResponseSender().send("{\"message\":\"The body is larger than the server accepts\"}");
            return;
        }
        LOG.debug("The body of a specification was not read: {}", e.getClass().getName());
        exchange.setStatusCode(StatusCodes.INTERNAL_SERVER_ERROR);
        exchange.endExchange();
    }

    /**
     * Reads the text of a specification and checks it without running it, in this order, each step only when the one
     * before it found no error:
     * <ol>
     *   <li>a text that is empty or holds only white space is one error, {@value #EMPTY};</li>
     *   <li>the text is read into the model ({@link SpecificationReader}); its mistakes, of the syntax
     *       ({@code syntax.*}) and of what the model cannot hold ({@code model.*}), are the diagnostics;</li>
     *   <li>the model is checked ({@link SpecificationCheck#of(io.descoped.dc.api.model.Specification)}): the checks
     *       on the model, the limits of dc, and the compile of its texts and queries. Each of their diagnostics gets
     *       its place in the text where one is known ({@link DiagnosticPlaces}).</li>
     * </ol>
     * {@code PUT /tasks} and {@code POST /specifications/validate} run this on their body, and the image's command
     * {@code CheckSpecifications} on each file. It builds no worker and resolves no processor or certificate bundle.
     *
     * @param file the name of the text, which the origin of each diagnostic names: {@value #BODY} for a body, the
     *             path for a file
     * @param text the text
     * @return the model and every diagnostic, errors and warnings
     */
    public static CheckedSpecification check(String file, String text) {
        return check(file, text, Map.of());
    }

    /**
     * Reads the text of a specification and checks it as {@link #check(String, String)} does, for a run given these
     * values for its parameters: a name that is not a parameter of the specification, and a value that does not read
     * as the type of its parameter's default, is an error.
     *
     * @param file       the name of the file the text is from, for the places of the diagnostics
     * @param text       the text
     * @param parameters the values given for the specification's parameters, as text
     * @return the model when nothing is an error, and every diagnostic
     */
    public static CheckedSpecification check(String file, String text, Map<String, String> parameters) {
        if (text == null || text.isBlank()) {
            // no address, no field and no place: there is nothing to point at
            return new CheckedSpecification(null, List.of(Diagnostic.error(EMPTY, null, null, "The specification is "
                    + "empty")));
        }
        ReadResult read = SpecificationReader.read(file, text, SpecificationCheck.language());
        if (read.hasErrors()) {
            return new CheckedSpecification(null, read.diagnostics());
        }
        SpecificationCheck check = SpecificationCheck.of(read.specification(), parameters);
        return new CheckedSpecification(check.hasErrors() ? null : read.specification(),
                DiagnosticPlaces.of(check, read.places()));
    }
}
