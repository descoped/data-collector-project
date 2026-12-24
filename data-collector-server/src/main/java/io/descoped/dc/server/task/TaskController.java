package io.descoped.dc.server.task;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.descoped.config.DynamicConfiguration;
import io.descoped.dc.core.executor.ParameterException;
import io.descoped.dc.server.PrettyJson;
import io.descoped.dc.server.base.spi.Controller;
import io.descoped.dc.server.base.spi.HttpMethod;
import io.descoped.dc.server.specification.CheckedSpecification;
import io.descoped.dc.server.specification.DiagnosticsAnswer;
import io.descoped.dc.server.specification.RefusedSpecificationException;
import io.descoped.dc.server.specification.SpecificationBody;
import io.undertow.server.HttpServerExchange;
import io.undertow.util.Headers;
import io.undertow.util.StatusCodes;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Deque;
import java.util.LinkedList;
import java.util.List;
import java.util.Set;

/**
 * Serves {@code /tasks}: starts a specification, with the settings of its task and the values of its parameters as
 * query parameters ({@link TaskSettings}), lists the running ones and cancels one.
 */
public class TaskController implements Controller {

    private static final ObjectMapper JSON = new ObjectMapper();

    private static final String TASKS = "/tasks";
    private static final Logger LOG = LoggerFactory.getLogger(TaskController.class);

    private final int maxBodyBytes;
    private final WorkerService workerService;

    /**
     * Creates the controller.
     *
     * @param configuration the server's configuration: the largest body ({@value SpecificationBody#MAX_BODY_BYTES})
     * @param workerService the worker service
     */
    public TaskController(DynamicConfiguration configuration, WorkerService workerService) {
        this.maxBodyBytes = SpecificationBody.maxBodyBytes(configuration);
        this.workerService = workerService;
    }

    @Override
    public String contextPath() {
        return TASKS;
    }

    @Override
    public Set<HttpMethod> allowedMethods() {
        return Set.of(HttpMethod.PUT, HttpMethod.GET, HttpMethod.DELETE);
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


    // settings that are refused create no task, and the body is not read: the answer says why
    private void createWorkerTask(HttpServerExchange exchange) {
        TaskSettings settings;
        try {
            settings = TaskSettings.of(exchange.getQueryParameters());
        } catch (IllegalArgumentException e) {
            refuse(exchange, e.getMessage());
            return;
        }
        SpecificationBody.receive(exchange, maxBodyBytes, (received, body) -> createWorkerTask(received, body, settings));
    }

    // a specification that is refused creates no task: the answer lists why, with the warnings of the check
    private void createWorkerTask(HttpServerExchange exchange, String body, TaskSettings settings) {
        CheckedSpecification checked = SpecificationBody.check(SpecificationBody.BODY, body, settings.parameters());
        if (checked.hasErrors()) {
            refuse(exchange, new RefusedSpecificationException(checked.diagnostics()));
            return;
        }
        try {
            String workerId = workerService.createOrRejectTask(checked.model(), settings);
            if (workerId == null) {
                exchange.setStatusCode(StatusCodes.CONFLICT);
                return;
            }
            exchange.getResponseHeaders().put(Headers.LOCATION, TASKS + "/" + workerId);
            exchange.setStatusCode(StatusCodes.CREATED);
        } catch (RefusedSpecificationException e) {
            refuse(exchange, e);
        } catch (ParameterException e) {
            // a fault of the parameters: a default that cannot be evaluated, or a topic they fill in that is null
            // somewhere or no topic name; the message names the parameter or the field, never a value. Any other
            // failure, of the configuration among them, is the server's
            LOG.info("{}", e.getMessage());
            refuse(exchange, e.getMessage());
        }
    }

    // 400 with a message
    private static void refuse(HttpServerExchange exchange, String message) {
        ObjectNode answer = JSON.createObjectNode();
        answer.put("message", message);
        exchange.setStatusCode(400);
        exchange.getResponseHeaders().put(Headers.CONTENT_TYPE, "application/json");
        exchange.getResponseSender().send(PrettyJson.of(answer));
    }

    // the log names the codes, never what the body holds
    private static void refuse(HttpServerExchange exchange, RefusedSpecificationException refused) {
        LOG.info("{}", refused.getMessage());
        DiagnosticsAnswer.refused(exchange, refused.diagnostics());
    }


    private void getTaskList(HttpServerExchange exchange) {
        List<WorkManager.Task> tasks = workerService.list();
        String responseBody = PrettyJson.of(tasks);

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
