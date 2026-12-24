package io.descoped.dc.server.integrity;

import io.descoped.config.DynamicConfiguration;
import io.descoped.dc.server.db.SequenceDbHelper;
import io.descoped.dc.server.PrettyJson;
import io.descoped.dc.server.base.spi.Controller;
import io.descoped.dc.server.base.spi.HttpMethod;
import io.undertow.server.HttpServerExchange;
import io.undertow.util.Headers;

import io.undertow.util.StatusCodes;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Path;
import java.util.Deque;
import java.util.LinkedList;
import java.util.List;
import java.util.Set;

/**
 * Serves {@code /check-integrity}: starts, reports and cancels integrity checks of topics.
 */
public class IntegrityCheckController implements Controller {


    private static final String APPLICATION_JSON = "application/json";

    final DynamicConfiguration configuration;
    final IntegrityCheckService service;

    /**
     * Creates the controller.
     *
     * @param configuration the configuration
     * @param service       the integrity check service
     */
    public IntegrityCheckController(DynamicConfiguration configuration, IntegrityCheckService service) {
        this.configuration = configuration;
        this.service = service;
    }

    @Override
    public String contextPath() {
        return "/check-integrity";
    }

    @Override
    public Set<HttpMethod> allowedMethods() {
        return Set.of(HttpMethod.GET, HttpMethod.PUT, HttpMethod.DELETE);
    }

    @Override
    public void handleRequest(HttpServerExchange exchange) throws Exception {
        if ("put".equalsIgnoreCase(exchange.getRequestMethod().toString()) && exchange.getRequestPath().startsWith(contextPath())) {
            createJob(exchange);
            return;
        }

        if ("get".equalsIgnoreCase(exchange.getRequestMethod().toString())) {
            if (contextPath().equals(exchange.getRequestPath())) {
                getJobList(exchange);
                return;
            }

            // the last of three segments: a topic may be named full, or end with it
            if (exchange.getRequestPath().split("/").length == 4 && exchange.getRequestPath().endsWith("/full")) {
                getFullJobSummary(exchange);
                return;
            }

            if (exchange.getRequestPath().startsWith(contextPath())) {
                getJobSummary(exchange);
                return;
            }
        }

        if ("delete".equalsIgnoreCase(exchange.getRequestMethod().toString()) && exchange.getRequestPath().startsWith(contextPath())) {
            cancelJob(exchange);
            return;
        }

        exchange.setStatusCode(400);
    }

    Deque<String> parseRequestPath(HttpServerExchange exchange, int expectedPathElements) {
        String[] path = exchange.getRequestPath().split("/");
        if (path.length != expectedPathElements) {
            exchange.setStatusCode(400);
            return null;
        }
        return new LinkedList<>(List.of(path));
    }

    // PUT /check-integrity/TOPIC
    void createJob(HttpServerExchange exchange) {
        Deque<String> pathElements = parseRequestPath(exchange, 3);
        if (pathElements == null) return;
        String topic = pathElements.pollLast();
        if (!SequenceDbHelper.isDirectoryName(topic)) {
            exchange.setStatusCode(400);
            return;
        }
        if (service.isJobRunning(topic)) {
            exchange.setStatusCode(StatusCodes.CONFLICT);
            return;
        }
        service.removeJobIfClosed(topic);
        // another request may have started the topic's job since the check above
        exchange.setStatusCode(service.createJob(topic) ? 201 : StatusCodes.CONFLICT);
    }

    // GET /check-integrity
    void getJobList(HttpServerExchange exchange) {
        List<IntegrityCheckService.JobStatus> runningJobs = service.getJobs();
        String responseBody = PrettyJson.of(runningJobs);

        exchange.setStatusCode(200);
        exchange.getResponseHeaders().put(Headers.CONTENT_TYPE, APPLICATION_JSON);
        exchange.getResponseSender().send(responseBody);
    }

    // GET /check-integrity/TOPIC
    void getJobSummary(HttpServerExchange exchange) {
        Deque<String> pathElements = parseRequestPath(exchange, 3);
        if (pathElements == null) return;
        String topic = pathElements.pollLast();
        if (!SequenceDbHelper.isDirectoryName(topic)) {
            exchange.setStatusCode(400);
            return;
        }
        if (!service.hasJob(topic)) {
            exchange.setStatusCode(400);
            return;
        }
        IntegrityCheckJobSummary.Summary summary = service.getJobSummary(topic);
        if (summary == null) {
            exchange.setStatusCode(404);
            return;
        }
        String responseBody = PrettyJson.of(summary);

        exchange.setStatusCode(200);
        exchange.getResponseHeaders().put(Headers.CONTENT_TYPE, APPLICATION_JSON);
        exchange.getResponseSender().send(responseBody);
    }

    // GET /check-integrity/TOPIC/full
    void getFullJobSummary(HttpServerExchange exchange) {
        Deque<String> pathElements = parseRequestPath(exchange, 4);
        if (pathElements == null) return;
        pathElements.pollLast();
        String topic = pathElements.pollLast();
        if (!SequenceDbHelper.isDirectoryName(topic)) {
            exchange.setStatusCode(400);
            return;
        }
        if (!service.hasJob(topic)) {
            exchange.setStatusCode(400);
            return;
        }

        IntegrityCheckJobSummary.Summary summary = service.getJobSummary(topic);
        // the full summary is written to a file once, so not before the check has ended
        if (summary != null && "RUNNING".equals(summary.status)) {
            exchange.setStatusCode(StatusCodes.CONFLICT);
            return;
        }
        // a check that failed before it wrote its report has none
        if (summary == null || summary.reportPath == null || summary.reportId == null) {
            exchange.setStatusCode(404);
            return;
        }
        Path summaryReportFilePath = summary.reportPath.resolve(topic + ".json");

        if (!summaryReportFilePath.toFile().exists()) {
            service.writeJobSummaryReport(summaryReportFilePath, summary);
        }

        exchange.setStatusCode(200);
        exchange.getResponseHeaders().put(Headers.CONTENT_TYPE, APPLICATION_JSON);
        exchange.startBlocking();
        try (OutputStream outputStream = exchange.getOutputStream()) {
            try (InputStream inputStream = new FileInputStream(summaryReportFilePath.toFile())) {
                byte[] buf = new byte[8192];
                int c;
                while ((c = inputStream.read(buf, 0, buf.length)) > 0) {
                    outputStream.write(buf, 0, c);
                    outputStream.flush();
                }
            }
        } catch (IOException e) {
            throw new RuntimeException(e);
        }
        exchange.endExchange();
    }

    // DELETE /check-integrity/TOPIC
    void cancelJob(HttpServerExchange exchange) {
        Deque<String> pathElements = parseRequestPath(exchange, 3);
        if (pathElements == null) return;
        String topic = pathElements.pollLast();
        if (!SequenceDbHelper.isDirectoryName(topic)) {
            exchange.setStatusCode(400);
            return;
        }
        if (!service.isJobRunning(topic)) {
            exchange.setStatusCode(400);
            return;
        }
        service.cancelJob(topic);
        exchange.setStatusCode(200);
    }
}
