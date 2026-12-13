package io.descoped.dc.server.recovery;

import io.descoped.dc.core.util.CommonUtils;
import io.descoped.dc.server.db.SequenceDbHelper;
import io.descoped.dc.server.PrettyJson;
import io.descoped.dc.server.base.controller.PathDispatcher;
import io.descoped.dc.server.base.controller.PathHandler;
import io.descoped.dc.server.base.spi.Controller;
import io.descoped.dc.server.base.spi.HttpMethod;
import io.undertow.server.HttpServerExchange;
import io.undertow.util.Headers;
import io.undertow.util.StatusCodes;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletableFuture;

import static io.descoped.dc.server.base.spi.HttpMethod.DELETE;
import static io.descoped.dc.server.base.spi.HttpMethod.GET;
import static io.descoped.dc.server.base.spi.HttpMethod.PUT;

/**
 * Serves {@code /recovery}: copies a topic to another without duplicate positions.
 */
public class RecoveryController implements Controller {


    private static final Logger LOG = LoggerFactory.getLogger(RecoveryController.class);

    private static final String TOPIC = "topic";
    private static final String TOPIC_PATH = "/recovery/{" + TOPIC + "}";

    private final PathDispatcher dispatcher;
    private final RecoveryService service;


    /**
     * Creates the controller.
     *
     * @param service the recovery service
     */
    public RecoveryController(RecoveryService service) {
        this.service = service;
        dispatcher = PathDispatcher.create();
        dispatcher.bind(TOPIC_PATH, PUT, this::createWorker);
        dispatcher.bind("/recovery", GET, this::getWorkerList);
        dispatcher.bind(TOPIC_PATH, GET, this::getWorkerSummary);
        dispatcher.bind(TOPIC_PATH, DELETE, this::cancelWorker);
    }

    @Override
    public String contextPath() {
        return "/recovery";
    }

    @Override
    public Set<HttpMethod> allowedMethods() {
        return Set.of(GET, PUT, DELETE);
    }

    @Override
    public void handleRequest(HttpServerExchange exchange) throws Exception {
        try {
            PathHandler handler = dispatcher.dispatch(
                    exchange.getRequestPath(),
                    HttpMethod.valueOf(exchange.getRequestMethod().toString().toUpperCase()),
                    exchange);

            if (!exchange.isComplete()) {
                exchange.setStatusCode(handler.statusCode());
            }

        } catch (Exception e) {
            LOG.error("Request error: {}", CommonUtils.captureStackTrace(e));
            exchange.setStatusCode(400);
        }
    }

    boolean isRunning(String topic) {
        if (service.isActive(topic)) {
            return true;
        }
        CompletableFuture<RecoveryWorker> future = service.jobFutures.get(topic);
        RecoveryWorker worker = service.jobs.get(topic);
        if (worker == null && future != null && !future.isDone()) {
            try {
                int failCount = 10;
                while (failCount > 0 && (worker = service.jobs.get(topic)) == null) {
                    Thread.sleep(10);
                    failCount--;
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new RuntimeException(e);
            }
        }
        if (worker == null) {
            return false;
        }
        return worker.monitor().running.get();
    }

    // PUT /recovery/{topic}?toTopic=TARGET_TOPIC
    private int createWorker(PathHandler handler) {
        String fromTopic = handler.parameters().get(TOPIC);
        if (!SequenceDbHelper.isDirectoryName(fromTopic)) {
            return StatusCodes.BAD_REQUEST;
        }
        if (isRunning(fromTopic)) {
            return StatusCodes.CONFLICT;
        }
        if (!handler.exchange().getQueryParameters().containsKey("toTopic")) {
            return StatusCodes.BAD_REQUEST;
        }
        String toTopic = handler.exchange().getQueryParameters().get("toTopic").getFirst();
        if (!SequenceDbHelper.isDirectoryName(toTopic) || toTopic.equals(fromTopic)) {
            return StatusCodes.BAD_REQUEST;
        }
        // another request may have started a recovery of the topic since the check above
        return service.createRecoveryWorker(fromTopic, toTopic) ? StatusCodes.CREATED : StatusCodes.CONFLICT;
    }

    // GET /recovery
    private int getWorkerList(PathHandler handler) {
        List<String> list = service.getSequenceDatabaseList().stream().map(path -> path.getFileName().toString()).toList();
        String indexListJson = PrettyJson.of(list);
        handler.exchange().getResponseHeaders().put(Headers.CONTENT_TYPE, "application/json");
        handler.exchange().getResponseSender().send(indexListJson);
        return StatusCodes.OK;
    }

    // GET /recovery/{topic}: the summary of the topic's recovery
    private int getWorkerSummary(PathHandler handler) {
        String fromTopic = handler.parameters().get(TOPIC);
        if (!SequenceDbHelper.isDirectoryName(fromTopic)) {
            return StatusCodes.BAD_REQUEST;
        }
        RecoveryWorker recoveryWorker = service.jobs.get(fromTopic);
        if (recoveryWorker == null) {
            return StatusCodes.BAD_REQUEST;
        }
        RecoveryMonitor.Summary summary = recoveryWorker.summary();
        String summaryJson = PrettyJson.of(summary);
        handler.exchange().getResponseHeaders().put(Headers.CONTENT_TYPE, "application/json");
        handler.exchange().getResponseSender().send(summaryJson);
        return StatusCodes.OK;
    }

    // DELETE /recovery/{topic}: cancels the topic's recovery
    private int cancelWorker(PathHandler handler) {
        String fromTopic = handler.parameters().get(TOPIC);
        if (!SequenceDbHelper.isDirectoryName(fromTopic)) {
            return StatusCodes.BAD_REQUEST;
        }
        if (!isRunning(fromTopic)) {
            return StatusCodes.NOT_FOUND;
        }
        service.cancel(fromTopic);
        return StatusCodes.OK;
    }
}
