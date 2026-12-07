package io.descoped.dc.server.specification;

import io.descoped.config.DynamicConfiguration;
import io.descoped.dc.api.plan.Diagnostic;
import io.descoped.dc.application.spi.Controller;
import io.descoped.dc.application.spi.HttpMethod;
import io.descoped.dc.core.executor.DryRun;
import io.descoped.dc.core.executor.DryRunRefusedException;
import io.descoped.dc.core.http.HeaderDefaults;
import io.descoped.dc.core.security.Masking;
import io.descoped.dc.server.task.TaskSettings;
import io.undertow.server.HttpServerExchange;

import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Serves {@code /specifications}: {@code POST /specifications/validate} checks the text of a specification without
 * running it, and {@code POST /specifications/dry-run?function=<id>} tries one request function of it against a saved
 * response, with nothing sent and nothing stored ({@link DryRun}). The check is the one {@code PUT /tasks} runs before
 * it starts a task ({@link SpecificationBody#check(String, String)}); neither creates a task, opens a topic or sends a
 * request to a source.
 * <p>
 * A dry run sees none of the server's configuration, so that no configuration value reaches its answer: a
 * {@code setting} reads nothing in it. It sees only the server's secret headers ({@link Masking#SECRET_HEADERS_KEY}),
 * which its answer masks. Neither endpoint logs
 * a body, the text of a specification or the value of a variable.
 */
public class SpecificationController implements Controller {

    private static final String SPECIFICATIONS = "/specifications";
    private static final String VALIDATE = SPECIFICATIONS + "/validate";
    private static final String DRY_RUN = SPECIFICATIONS + "/dry-run";
    private static final String FUNCTION = "function";

    private final Map<String, String> dryRunConfiguration;
    private final int maxBodyBytes;

    /**
     * Creates the controller.
     *
     * @param configuration the server's configuration: the largest body ({@value SpecificationBody#MAX_BODY_BYTES}),
     *                      and the secret headers and the keys of the headers dc adds to a request, the only part a
     *                      dry run reads
     */
    public SpecificationController(DynamicConfiguration configuration) {
        this.maxBodyBytes = SpecificationBody.maxBodyBytes(configuration);
        Map<String, String> dryRun = new LinkedHashMap<>();
        Map<String, String> configured = configuration.asMap();
        for (String key : List.of(Masking.SECRET_HEADERS_KEY, HeaderDefaults.USER_AGENT_KEY,
                HeaderDefaults.CONTACT_KEY, HeaderDefaults.ACCEPT_LANGUAGE_KEY)) {
            String value = configured.get(key);
            if (value != null) {
                dryRun.put(key, value);
            }
        }
        this.dryRunConfiguration = Map.copyOf(dryRun);
    }

    @Override
    public String contextPath() {
        return SPECIFICATIONS;
    }

    @Override
    public Set<HttpMethod> allowedMethods() {
        return Set.of(HttpMethod.POST);
    }

    @Override
    public void handleRequest(HttpServerExchange exchange) {
        if ("post".equalsIgnoreCase(exchange.getRequestMethod().toString()) && VALIDATE.equals(exchange.getRequestPath())) {
            validate(exchange);
            return;
        }
        if ("post".equalsIgnoreCase(exchange.getRequestMethod().toString()) && DRY_RUN.equals(exchange.getRequestPath())) {
            SpecificationBody.receive(exchange, maxBodyBytes, this::dryRun);
            return;
        }
        exchange.setStatusCode(400);
    }

    // the query is read as PUT /tasks reads it: limit, read-ahead and debug are settings, every other name a value of
    // a parameter of the specification, and a name given twice, or a setting with a value it does not take, is 400
    // with a message, before the body is read
    private void validate(HttpServerExchange exchange) {
        TaskSettings settings;
        try {
            settings = TaskSettings.of(exchange.getQueryParameters());
        } catch (IllegalArgumentException e) {
            DryRunAnswer.refused(exchange, e.getMessage());
            return;
        }
        SpecificationBody.receive(exchange, maxBodyBytes, (received, body) -> validate(received, body, settings));
    }

    // the request was understood whatever the text is, so the answer is 200, also for a body that does not read; the
    // values of the parameters are checked as a task's are
    private static void validate(HttpServerExchange exchange, String body, TaskSettings settings) {
        DiagnosticsAnswer.validated(exchange, SpecificationBody.check(SpecificationBody.BODY, body,
                settings.parameters()).diagnostics());
    }

    // the body is read, the text checked as PUT /tasks checks it, and the function tried; a text the check refuses is
    // answered with its diagnostics, each placed in the text of the specification
    private void dryRun(HttpServerExchange exchange, String body) {
        Deque<String> functions = exchange.getQueryParameters().get(FUNCTION);
        if (functions == null || functions.size() != 1 || functions.getFirst().isBlank()) {
            DryRunAnswer.refused(exchange, "Give the id of the function to try, once, as the query parameter 'function'");
            return;
        }
        DryRunBody read;
        try {
            read = DryRunBody.read(body);
        } catch (DryRunBody.Unreadable e) {
            DryRunAnswer.refused(exchange, e.getMessage());
            return;
        }
        CheckedSpecification checked = SpecificationBody.check(DryRunBody.SPECIFICATION_FILE, read.specification(),
                read.parameters());
        if (checked.hasErrors()) {
            DiagnosticsAnswer.refused(exchange, checked.diagnostics());
            return;
        }
        DryRun.Result result;
        try {
            result = DryRun.run(checked.model(), functions.getFirst(), read.response(), read.parameters(),
                    read.arguments(), dryRunConfiguration);
        } catch (DryRunRefusedException e) {
            DryRunAnswer.refused(exchange, e.getMessage());
            return;
        }
        List<Diagnostic> warnings = checked.diagnostics();
        DryRunAnswer.tried(exchange, result, warnings);
    }
}
