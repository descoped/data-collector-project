package io.descoped.dc.server.specification;

import com.fasterxml.jackson.databind.node.ObjectNode;
import io.descoped.config.DynamicConfiguration;
import io.descoped.dc.api.plan.Diagnostic;
import io.descoped.dc.core.executor.DryRun;
import io.descoped.dc.core.executor.DryRunRefusedException;
import io.descoped.dc.core.executor.SpecificationCheck;
import io.descoped.dc.core.http.HeaderDefaults;
import io.descoped.dc.core.security.Masking;
import io.descoped.dc.dsl.SpecificationFormatter;
import io.descoped.dc.server.JsonAnswers;
import io.descoped.dc.server.RequestPaths;
import io.descoped.dc.server.base.spi.Controller;
import io.descoped.dc.server.base.spi.HttpMethod;
import io.descoped.dc.server.task.TaskSettings;
import io.undertow.server.HttpServerExchange;

import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Serves {@code /specifications}:
 * <ul>
 *     <li>{@code POST /specifications/validate} checks the text of a specification without running it, and
 *     {@code POST /specifications/dry-run?function=<id>} tries one request function of it against a saved response,
 *     with nothing sent and nothing stored ({@link DryRun}). The check is the one {@code PUT /tasks} runs before it
 *     starts a task ({@link SpecificationBody#check(String, String)});</li>
 *     <li>{@code POST /specifications/format} prints a text in the one layout of the language;</li>
 *     <li>{@code GET /specifications/draft} lists the readers of API documents, and {@code POST} drafts a
 *     specification from one ({@link SpecificationDrafting});</li>
 *     <li>{@code GET /specifications} lists the stored specifications, and {@code GET}, {@code PUT} and
 *     {@code DELETE /specifications/<name>} read, write and delete one ({@link StoredSpecifications}).</li>
 * </ul>
 * None creates a task, opens a topic or sends a request to a source.
 * <p>
 * A dry run sees none of the server's configuration, so that no configuration value reaches its answer: a
 * {@code setting} reads nothing in it. It sees only the server's secret headers ({@link Masking#SECRET_HEADERS_KEY}),
 * which its answer masks. No endpoint logs
 * a body, the text of a specification or the value of a variable.
 */
public class SpecificationController implements Controller {

    private static final String SPECIFICATIONS = "/specifications";
    private static final String GET = "GET";
    private static final String POST = "POST";
    private static final Set<String> POST_ONLY = Set.of("validate", "dry-run", "format");
    private static final String FUNCTION = "function";

    private final Map<String, String> dryRunConfiguration;
    private final int maxBodyBytes;
    private final DraftHandler drafts;
    private final StoredSpecificationHandler stored;

    /**
     * Creates the controller.
     *
     * @param configuration the server's configuration: the largest body ({@value SpecificationBody#MAX_BODY_BYTES}),
     *                      the folder of the stored specifications ({@value StoredSpecifications#DIRECTORY}), and the secret headers and the keys of the headers dc adds to a request, the only part a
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
        this.drafts = new DraftHandler(maxBodyBytes);
        this.stored = new StoredSpecificationHandler(new StoredSpecifications(configuration), maxBodyBytes);
    }

    @Override
    public String contextPath() {
        return SPECIFICATIONS;
    }

    @Override
    public Set<HttpMethod> allowedMethods() {
        return Set.of(HttpMethod.GET, HttpMethod.POST, HttpMethod.PUT, HttpMethod.DELETE);
    }

    @Override
    public void handleRequest(HttpServerExchange exchange) {
        String method = exchange.getRequestMethod().toString().toUpperCase(Locale.ROOT);
        List<String> path = RequestPaths.below(exchange);
        if (path != null && path.isEmpty() && GET.equals(method)) {
            stored.list(exchange);
            return;
        }
        if (path == null || path.size() != 1) {
            exchange.setStatusCode(400);
            return;
        }
        String name = path.getFirst();
        if (POST.equals(method)) {
            post(exchange, name);
            return;
        }
        if (POST_ONLY.contains(name)) {
            exchange.setStatusCode(400);
            return;
        }
        if (GET.equals(method) && "draft".equals(name)) {
            drafts.readers(exchange);
            return;
        }
        if (GET.equals(method) || "PUT".equals(method) || "DELETE".equals(method)) {
            stored.one(exchange, method, name);
            return;
        }
        exchange.setStatusCode(400);
    }

    private void post(HttpServerExchange exchange, String name) {
        switch (name) {
            case "validate" -> validate(exchange);
            case "dry-run" -> SpecificationBody.receive(exchange, maxBodyBytes, this::dryRun);
            case "format" -> SpecificationBody.receive(exchange, maxBodyBytes, SpecificationController::format);
            case "draft" -> drafts.draft(exchange);
            default -> exchange.setStatusCode(400);
        }
    }

    // the text in the formatter's layout, or, for a text with a mistake, no text and the mistakes as the check gives
    // them
    private static void format(HttpServerExchange exchange, String body) {
        String formatted = null;
        List<Diagnostic> diagnostics = List.of();
        if (!body.isBlank()) {
            formatted = SpecificationFormatter.format(SpecificationBody.BODY, body, SpecificationCheck.language())
                    .text();
        }
        if (formatted == null) {
            diagnostics = SpecificationBody.check(SpecificationBody.BODY, body).diagnostics();
        }
        ObjectNode answer = JsonAnswers.object();
        answer.put("text", formatted);
        answer.set("diagnostics", DiagnosticsAnswer.array(diagnostics));
        JsonAnswers.send(exchange, 200, answer);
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
