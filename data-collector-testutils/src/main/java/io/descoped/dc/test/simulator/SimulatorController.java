package io.descoped.dc.test.simulator;

import io.descoped.dc.application.spi.Controller;
import io.descoped.dc.application.spi.HttpMethod;
import io.undertow.server.HttpServerExchange;
import io.undertow.util.DateUtils;
import io.undertow.util.Headers;

import java.util.Date;
import java.util.Set;

/**
 * Serves the sources of {@link Simulator} under {@code /simulated/<source>/}.
 */
public class SimulatorController implements Controller {

    /**
     * Creates the controller; the test server creates it.
     */
    public SimulatorController() {
        // the sources are in Simulator
    }

    @Override
    public String contextPath() {
        return Simulator.CONTEXT_PATH;
    }

    @Override
    public Set<HttpMethod> allowedMethods() {
        return Set.of(HttpMethod.values());
    }

    @Override
    public void handleRequest(HttpServerExchange exchange) throws Exception {
        if (exchange.isInIoThread()) {
            exchange.dispatch(this);
            return;
        }
        exchange.startBlocking();
        String uri = exchange.getRequestURI();
        int start = uri.indexOf(Simulator.CONTEXT_PATH + "/");
        String path = start < 0 ? "" : uri.substring(start + Simulator.CONTEXT_PATH.length());
        int slash = path.indexOf('/', 1);
        String name = slash < 0 ? path.substring(Math.min(1, path.length())) : path.substring(1, slash);
        SimulatedSource source = Simulator.SOURCES.get(name);
        if (source == null) {
            exchange.setStatusCode(404);
            exchange.getResponseHeaders().put(Headers.CONTENT_TYPE, "text/plain");
            exchange.getResponseSender().send("No simulated source in the request path");
            return;
        }
        date(exchange);
        source.handle(exchange, slash < 0 ? "/" : path.substring(slash));
    }

    // dc compares an issuer's Date with its own clock. Undertow's cached Date is one for the whole JVM and stops for
    // good when the server that filled it stops within that second, as a test's server does; a source that writes its
    // own keeps it
    static void date(HttpServerExchange exchange) {
        exchange.getResponseHeaders().put(Headers.DATE, DateUtils.toDateString(new Date()));
    }
}
