package io.descoped.dc.server.limits;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.descoped.dc.application.spi.Controller;
import io.descoped.dc.application.spi.HttpMethod;
import io.descoped.dc.core.executor.HostStatus;
import io.descoped.dc.core.health.HostLimits;
import io.descoped.dc.server.PrettyJson;
import io.undertow.server.HttpServerExchange;
import io.undertow.util.Headers;

import java.util.Optional;
import java.util.Set;

/**
 * Serves {@code /limits}: the host limiter the server's tasks share, by host. {@code GET /limits} lists each host it
 * holds with its state (the limit at once, the requests in flight and waiting, the spacing, a pause, a block in force
 * and why, the tasks on the host and those whose work there its blocks ended, the ceiling a block left, and, when
 * instances of dc share a store of host state, this instance's share, the instances holding a lease and whether it
 * holds the safe share), and each host
 * the store of host state keeps that it holds no gate for, marked {@code "stored": true}, as the health section
 * {@code host-limits} does; {@code GET /limits/<host>} gives one host, or {@code 404} when the limiter and its store
 * hold nothing for it. {@code DELETE /limits/<host>} ends the block in force of a host now, as its cool-down would (the
 * next attempt probes the host at 1 at once), and a hold of its budgets (a long {@code Retry-After}), in memory and in
 * the store, and is logged at INFO: {@code 200} with the host's state when a block or a hold was ended, {@code 409}
 * when the host has neither in force, {@code 404} when the limiter
 * and its store hold nothing for it. What the limiter learned and a block outlive a restart in the store (the
 * server's LMDB). Another method, or a path below a host, is {@code 400} with an empty body. Authenticated as every
 * endpoint is; an answer holds host names and numbers only, never a URL, a header or a body.
 */
public class LimitsController implements Controller {

    private static final ObjectMapper JSON = new ObjectMapper();

    private static final String LIMITS = "/limits";
    private static final String JSON_TYPE = "application/json";
    private static final String MESSAGE = "message";

    /**
     * Creates the controller.
     */
    public LimitsController() {
        // the state is the host limiter's, read for each request
    }

    @Override
    public String contextPath() {
        return LIMITS;
    }

    @Override
    public Set<HttpMethod> allowedMethods() {
        return Set.of(HttpMethod.GET, HttpMethod.DELETE);
    }

    @Override
    public void handleRequest(HttpServerExchange exchange) {
        String method = exchange.getRequestMethod().toString();
        String path = exchange.getRequestPath();
        if (path.equals(LIMITS) || path.equals(LIMITS + "/")) {
            if (!"get".equalsIgnoreCase(method)) {
                exchange.setStatusCode(400);
                return;
            }
            ObjectNode answer = JSON.createObjectNode();
            ArrayNode hosts = answer.putArray("hosts");
            HostLimits.hosts().forEach(host -> host(hosts.addObject(), host));
            send(exchange, 200, answer);
            return;
        }
        String name = path.substring(LIMITS.length() + 1);
        if (name.isEmpty() || name.contains("/")) {
            exchange.setStatusCode(400);
            return;
        }
        if ("get".equalsIgnoreCase(method)) {
            Optional<HostStatus> host = HostLimits.host(name);
            if (host.isEmpty()) {
                message(exchange, 404, "The host limiter holds nothing for that host");
                return;
            }
            ObjectNode answer = JSON.createObjectNode();
            host(answer, host.get());
            send(exchange, 200, answer);
            return;
        }
        if ("delete".equalsIgnoreCase(method)) {
            // cleared first, then the host read once, so the answer is one state: gone, no block, or cleared
            boolean cleared = HostLimits.clearBlock(name);
            Optional<HostStatus> host = HostLimits.host(name);
            if (host.isEmpty()) {
                message(exchange, 404, "The host limiter holds nothing for that host");
                return;
            }
            if (!cleared) {
                message(exchange, 409, "The host has no block or hold in force");
                return;
            }
            ObjectNode answer = JSON.createObjectNode();
            host(answer, host.get());
            send(exchange, 200, answer);
            return;
        }
        exchange.setStatusCode(400);
    }

    /**
     * Writes a host's state into a JSON object, as {@code GET /limits} and the dry run show it.
     *
     * @param node the object
     * @param host the host's state
     */
    public static void host(ObjectNode node, HostStatus host) {
        node.put("host", host.host());
        node.put("limit", host.limit());
        node.put("inFlight", host.inFlight());
        node.put("waiting", host.waiting());
        node.put("spacingMillis", host.spacingMillis());
        node.put("pauseMillis", host.pauseMillis());
        HostStatus.Block block = host.block();
        if (block == null) {
            node.putNull("block");
        } else {
            ObjectNode blockNode = node.putObject("block");
            blockNode.put("why", block.why());
            blockNode.put("endsInMillis", block.endsInMillis());
            blockNode.put("count", block.count());
        }
        node.put("tasks", host.tasks());
        node.put("tasksEnded", host.tasksEnded());
        if (host.ceiling() == null) {
            node.putNull("ceiling");
        } else {
            node.put("ceiling", host.ceiling().intValue());
        }
        node.put("stored", host.stored());
        if (host.share() == null) {
            node.putNull("share");
        } else {
            node.put("share", host.share().intValue());
        }
        node.put("instances", host.instances());
        node.put("fallback", host.fallback());
        ArrayNode budgets = node.putArray("budgets");
        for (HostStatus.Budget budget : host.budgets()) {
            ObjectNode one = budgets.addObject();
            one.put("window", budget.window());
            one.put("fixed", budget.fixed());
            one.put("units", budget.units());
            one.put("spent", budget.spent());
            one.put("left", budget.left());
            nullable(one, "renewsInMillis", budget.renewsInMillis());
            nullable(one, "sourceLeft", budget.sourceLeft());
            nullable(one, "heldForMillis", budget.heldForMillis());
        }
    }

    private static void nullable(ObjectNode node, String name, Long value) {
        if (value == null) {
            node.putNull(name);
        } else {
            node.put(name, value.longValue());
        }
    }

    private static void message(HttpServerExchange exchange, int status, String message) {
        ObjectNode answer = JSON.createObjectNode();
        answer.put(MESSAGE, message);
        send(exchange, status, answer);
    }

    private static void send(HttpServerExchange exchange, int status, ObjectNode answer) {
        exchange.setStatusCode(status);
        exchange.getResponseHeaders().put(Headers.CONTENT_TYPE, JSON_TYPE);
        exchange.getResponseSender().send(PrettyJson.of(answer));
    }
}
