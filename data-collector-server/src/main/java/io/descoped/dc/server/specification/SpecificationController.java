package io.descoped.dc.server.specification;

import io.descoped.dc.api.http.Request;
import io.descoped.dc.api.plan.Diagnostic;
import io.descoped.dc.application.spi.Controller;
import io.descoped.dc.core.executor.SpecificationCheck;
import io.undertow.server.HttpServerExchange;

import java.util.List;
import java.util.Set;

/**
 * Serves {@code /specifications}: {@code POST /specifications/validate} checks a specification without running it.
 * The check is the one {@code PUT /tasks} runs before it starts a task ({@link SpecificationCheck}); it creates no
 * task, opens no topic and sends no request to a source.
 */
public class SpecificationController implements Controller {

    private static final String SPECIFICATIONS = "/specifications";
    private static final String VALIDATE = SPECIFICATIONS + "/validate";

    /**
     * Creates the controller.
     */
    public SpecificationController() {
        // the check needs nothing of the server
    }

    @Override
    public String contextPath() {
        return SPECIFICATIONS;
    }

    @Override
    public Set<Request.Method> allowedMethods() {
        return Set.of(Request.Method.POST);
    }

    @Override
    public void handleRequest(HttpServerExchange exchange) {
        if ("post".equalsIgnoreCase(exchange.getRequestMethod().toString()) && VALIDATE.equals(exchange.getRequestPath())) {
            SpecificationBody.receive(exchange, SpecificationController::validate);
            return;
        }
        exchange.setStatusCode(400);
    }

    // the request was understood whatever the specification is, so the answer is 200, also for a body that is not a
    // specification
    private static void validate(HttpServerExchange exchange, String body) {
        List<Diagnostic> diagnostics;
        try {
            diagnostics = SpecificationCheck.of(SpecificationBody.read(body)).diagnostics();
        } catch (RefusedSpecificationException e) {
            diagnostics = e.diagnostics();
        }
        DiagnosticsAnswer.validated(exchange, diagnostics);
    }
}
