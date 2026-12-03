package io.descoped.dc.server.task;

import io.descoped.dc.api.Specification;
import io.descoped.dc.api.http.HttpStatus;
import io.descoped.dc.api.http.Request;
import io.descoped.dc.api.node.builder.SpecificationBuilder;
import io.descoped.dc.api.util.JsonParser;
import io.descoped.dc.application.spi.Controller;
import io.undertow.server.HttpHandler;
import io.undertow.server.HttpServerExchange;
import io.undertow.util.Headers;

import java.nio.charset.StandardCharsets;
import java.util.Deque;
import java.util.LinkedList;
import java.util.List;
import java.util.Set;

/**
 * Serves {@code /tasks}: starts a specification, lists the running ones and cancels one.
 */
public class TaskController implements Controller {

    private static final String TASKS = "/tasks";

    private final WorkerService workerService;

    /**
     * Creates the controller.
     *
     * @param workerService the worker service
     */
    public TaskController(WorkerService workerService) {
        this.workerService = workerService;
    }

    @Override
    public String contextPath() {
        return TASKS;
    }

    @Override
    public Set<Request.Method> allowedMethods() {
        return Set.of(Request.Method.PUT, Request.Method.GET, Request.Method.DELETE);
    }

    @Override
    public void handleRequest(HttpServerExchange exchange) throws Exception {
        if ("put".equalsIgnoreCase(exchange.getRequestMethod().toString()) && TASKS.equals(exchange.getRequestPath())) {
            createWorkerTask(exchange);
            return;
        }

        if ("get".equalsIgnoreCase(exchange.getRequestMethod().toString()) && TASKS.equals(exchange.getRequestPath())) {
            getTaskList(exchange);
            return;
        }

        if ("delete".equalsIgnoreCase(exchange.getRequestMethod().toString()) && exchange.getRequestPath().startsWith(TASKS)) {
            cancelTask(exchange);
            return;
        }

        exchange.setStatusCode(400);
    }


    private void createWorkerTask(HttpServerExchange exchange) {
        // a specification is UTF-8, whatever the request says: Undertow reads a body without a charset as ISO-8859-1.
        // Undertow calls back on the connection's I/O thread when the body was not all there at the first read (S2);
        // parsing, compiling and building the worker may block, so they go to a worker thread
        exchange.getRequestReceiver().receiveFullString((httpServerExchange, payload) -> {
            if (httpServerExchange.isInIoThread()) {
                httpServerExchange.dispatch((HttpHandler) dispatched -> createWorkerTask(dispatched, payload));
                return;
            }
            createWorkerTask(httpServerExchange, payload);
        }, StandardCharsets.UTF_8);
    }

    private void createWorkerTask(HttpServerExchange exchange, String payload) {
        SpecificationBuilder specificationBuilder = Specification.deserialize(payload);
        String workerId = workerService.createOrRejectTask(specificationBuilder);
        int statusCode = workerId != null ? HttpStatus.HTTP_CREATED.code() : HttpStatus.HTTP_CONFLICT.code();
        exchange.setStatusCode(statusCode);
    }


    private void getTaskList(HttpServerExchange exchange) {
        List<WorkManager.Task> tasks = workerService.list();
        JsonParser jsonParser = JsonParser.createJsonParser();
        String responseBody = jsonParser.toPrettyJSON(tasks);

        exchange.setStatusCode(200);
        exchange.getResponseHeaders().put(Headers.CONTENT_TYPE, "application/json");
        exchange.getResponseSender().send(responseBody);
    }

    private void cancelTask(HttpServerExchange exchange) {
        String[] path = exchange.getRequestPath().substring(1).split("/");
        if (path.length != 2) {
            exchange.setStatusCode(400);
            return;
        }
        Deque<String> pathElements = new LinkedList<>(List.of(path));
        String workerId = pathElements.pollLast();
        boolean canceled = workerService.cancelTask(workerId);
        if (!canceled) {
            exchange.setStatusCode(400);
            return;
        }
        exchange.setStatusCode(200);
    }
}
