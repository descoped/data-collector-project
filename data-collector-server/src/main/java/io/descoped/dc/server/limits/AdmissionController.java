package io.descoped.dc.server.limits;

import com.fasterxml.jackson.databind.node.ObjectNode;
import io.descoped.dc.api.fetch.AdmissionRefusedException;
import io.descoped.dc.core.admission.ClientAdmissions;
import io.descoped.dc.core.admission.ClientAdmissions.Admission;
import io.descoped.dc.core.admission.ClientAdmissions.Verdict;
import io.descoped.dc.server.JsonAnswers;
import io.descoped.dc.server.PrettyJson;
import io.descoped.dc.server.RequestPaths;
import io.descoped.dc.server.base.spi.Controller;
import io.descoped.dc.server.base.spi.HttpMethod;
import io.descoped.dc.server.specification.SpecificationBody;
import io.undertow.io.DefaultIoCallback;
import io.undertow.io.Sender;
import io.undertow.server.HttpHandler;
import io.undertow.server.HttpServerExchange;
import io.undertow.util.Headers;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;

/**
 * Serves {@code /admissions}: the host limiter the server's tasks share, for a client outside dc that sends requests of
 * its own to a host the operator declared ({@link DeclaredHosts}).
 * <ul>
 *     <li>{@code POST /admissions} waits until a request may be sent: {@code 201} with the id of its admission and its
 *     path in {@code Location}, {@code 409} with the reason when it is refused, or {@code 404} with the reason
 *     {@code undeclared}. The client sends its request only after a {@code 201}. A client that closed its connection
 *     while it waited holds no permit.</li>
 *     <li>{@code POST /admissions/<id>/answer} tells the status, the headers and what a cost line reads of the
 *     response, or, with an empty object, that none came, and gives the permit back.</li>
 *     <li>{@code DELETE /admissions/<id>} gives it back with nothing told.</li>
 * </ul>
 * An admission that ended, or that expired, is {@code 404}. No body, URL or header is logged. Authenticated as every
 * endpoint is.
 */
public class AdmissionController implements Controller {

    private static final String ADMISSIONS = "/admissions";
    // the headers of a response and what a cost line reads of it, never the response itself
    private static final int MAX_BODY_BYTES = 64 * 1024;

    private final AdmissionService service;

    /**
     * Creates the controller.
     *
     * @param service the admissions
     */
    public AdmissionController(AdmissionService service) {
        this.service = service;
    }

    @Override
    public String contextPath() {
        return ADMISSIONS;
    }

    @Override
    public Set<HttpMethod> allowedMethods() {
        return Set.of(HttpMethod.POST, HttpMethod.DELETE);
    }

    @Override
    public void handleRequest(HttpServerExchange exchange) {
        boolean post = "POST".equals(exchange.getRequestMethod().toString().toUpperCase(Locale.ROOT));
        List<String> path = RequestPaths.below(exchange).orElse(null);
        if (path != null && path.isEmpty() && post) {
            // the wait for a permit never holds one of the server's own threads
            SpecificationBody.receive(exchange, MAX_BODY_BYTES, (received, body) -> received.dispatch(service.waits(),
                    (HttpHandler) waiting -> admit(waiting, body)));
            return;
        }
        if (path != null && path.size() == 2 && post && "answer".equals(path.getLast())) {
            Admission admission = admission(exchange, path.getFirst());
            if (admission != null) {
                SpecificationBody.receive(exchange, MAX_BODY_BYTES, (received, body) -> answered(received, admission,
                        body));
            }
            return;
        }
        if (path != null && path.size() == 1 && !post) {
            Admission admission = admission(exchange, path.getFirst());
            if (admission != null && !admission.giveUp()) {
                ended(exchange);
            }
            return;
        }
        exchange.setStatusCode(400);
    }

    private void admit(HttpServerExchange exchange, String body) {
        AdmissionBody.Wanted wanted;
        try {
            wanted = AdmissionBody.Wanted.read(body);
        } catch (AdmissionBody.Unreadable e) {
            JsonAnswers.message(exchange, 400, e.getMessage());
            return;
        }
        if (!service.admissions().declares(wanted.url())) {
            // the reason tells a client this 404 from one of a path that is not dc's
            refused(exchange, 404, "undeclared", "The host is not declared: the operator declares one with "
                    + DeclaredHosts.PREFIX + "<name>.origin");
            return;
        }
        Admission admission;
        try {
            admission = service.admissions().admit(wanted.url(), wanted.method(), wanted.within());
        } catch (AdmissionRefusedException e) {
            refused(exchange, 409, e.reason().name().toLowerCase(Locale.ROOT).replace('_', '-'), e.getMessage());
            return;
        } catch (InterruptedException _) {
            Thread.currentThread().interrupt();
            JsonAnswers.message(exchange, 503, "The server is stopping");
            return;
        }
        if (Clients.isGone(exchange)) {
            // nobody would learn the id, and the place would be held until the admission expires
            admission.giveUp();
            exchange.endExchange();
            return;
        }
        ObjectNode answer = JsonAnswers.object();
        answer.put("id", admission.id().toString());
        answer.put("readsBody", admission.readsBody());
        answer.put("expiresInMillis", ClientAdmissions.LIFETIME.toMillis());
        exchange.getResponseHeaders().put(Headers.LOCATION, ADMISSIONS + "/" + admission.id());
        exchange.setStatusCode(201);
        exchange.getResponseHeaders().put(Headers.CONTENT_TYPE, "application/json");
        exchange.getResponseSender().send(PrettyJson.of(answer), new DefaultIoCallback() {
            @Override
            public void onException(HttpServerExchange failed, Sender sender, IOException exception) {
                admission.giveUp();
                super.onException(failed, sender, exception);
            }
        });
    }

    private static void answered(HttpServerExchange exchange, Admission admission, String body) {
        AdmissionBody.Told told;
        try {
            told = AdmissionBody.Told.read(body);
        } catch (AdmissionBody.Unreadable e) {
            JsonAnswers.message(exchange, 400, e.getMessage());
            return;
        }
        Verdict verdict = null;
        if (told.status() != null) {
            verdict = admission.answered(told.status(), told.headers(),
                    told.body() == null ? null : told.body().getBytes(StandardCharsets.UTF_8));
        } else if (admission.failed()) {
            verdict = Verdict.ACCEPTED;
        }
        if (verdict == null) {
            ended(exchange);
            return;
        }
        ObjectNode answer = JsonAnswers.object();
        answer.put("blocked", verdict == Verdict.BLOCKED);
        JsonAnswers.send(exchange, 200, answer);
    }

    // the admission a path names, or null once 404 is answered
    private Admission admission(HttpServerExchange exchange, String id) {
        Admission admission = null;
        try {
            admission = service.admissions().find(UUID.fromString(id));
        } catch (IllegalArgumentException _) {
            // no UUID names an admission: as below
        }
        if (admission == null) {
            ended(exchange);
        }
        return admission;
    }

    private static void ended(HttpServerExchange exchange) {
        JsonAnswers.message(exchange, 404, "There is no such admission: it ended or expired");
    }

    private static void refused(HttpServerExchange exchange, int status, String reason, String message) {
        ObjectNode answer = JsonAnswers.object();
        answer.put("reason", reason);
        answer.put("message", message);
        JsonAnswers.send(exchange, status, answer);
    }
}
