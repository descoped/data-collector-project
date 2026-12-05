package io.descoped.dc.server.specification;

import io.descoped.dc.api.plan.Diagnostic;
import io.descoped.dc.core.executor.SpecificationCheck;
import io.descoped.dc.dsl.model.ReadResult;
import io.descoped.dc.dsl.model.SpecificationReader;
import io.undertow.server.HttpHandler;
import io.undertow.server.HttpServerExchange;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Set;
import java.util.function.BiConsumer;

/**
 * A specification sent as the body of a request, or given as a file, as the text of the specification language:
 * received off the I/O thread, read into the model and checked.
 */
public final class SpecificationBody {

    /**
     * The name a body is read under: the file of the origin of its diagnostics.
     */
    public static final String BODY = "body";

    /**
     * The code of the diagnostic of a text that is empty or holds only white space.
     */
    public static final String EMPTY = "specification.empty";

    private SpecificationBody() {
    }

    /**
     * Receives the whole body, as UTF-8 whatever the request says, and hands it to the handler on a worker thread.
     * Undertow reads a body without a charset as ISO-8859-1, and calls back on the connection's I/O thread when the
     * body was not all there at the first read; reading, checking and building a worker may block, so the handler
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
        return check(file, text, Set.of());
    }

    /**
     * Reads the text of a specification and checks it as {@link #check(String, String)} does, for a run given
     * variables of these names, so that a read of one of them is not refused.
     *
     * @param file      the name of the file the text is from, for the places of the diagnostics
     * @param text      the text
     * @param variables the names of the variables the run is given
     * @return the model when nothing is an error, and every diagnostic
     */
    public static CheckedSpecification check(String file, String text, Set<String> variables) {
        if (text == null || text.isBlank()) {
            // no address, no field and no place: there is nothing to point at
            return new CheckedSpecification(null, List.of(Diagnostic.error(EMPTY, null, null, "The text is empty")));
        }
        ReadResult read = SpecificationReader.read(file, text);
        if (read.hasErrors()) {
            return new CheckedSpecification(null, read.diagnostics());
        }
        SpecificationCheck check = SpecificationCheck.of(read.specification(), variables);
        return new CheckedSpecification(check.hasErrors() ? null : read.specification(),
                DiagnosticPlaces.of(check, read.sourceMap()));
    }
}
