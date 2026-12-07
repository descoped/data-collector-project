package io.descoped.dc.application.controller;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.descoped.dc.api.health.HealthResource;
import io.descoped.dc.application.health.HealthResourceFactory;
import io.descoped.dc.application.spi.Controller;
import io.descoped.dc.application.spi.HttpMethod;
import io.undertow.server.HttpServerExchange;
import io.undertow.util.Headers;
import io.undertow.util.StatusCodes;

import java.io.UncheckedIOException;
import java.util.List;
import java.util.Set;
import java.util.function.Predicate;

/**
 * Serves {@code /health}, {@code /health/alive} and {@code /health/ready}.
 */
public class HealthController implements Controller {

    private static final ObjectMapper JSON = new ObjectMapper();

    private final HealthResourceFactory healthResourceFactory;

    /**
     * Creates the controller.
     *
     * @param healthResourceFactory the resources it renders
     */
    public HealthController(HealthResourceFactory healthResourceFactory) {
        this.healthResourceFactory = healthResourceFactory;
    }

    @Override
    public String contextPath() {
        return "/health";
    }

    @Override
    public Set<HttpMethod> allowedMethods() {
        return Set.of(HttpMethod.GET);
    }

    @Override
    public void handleRequest(HttpServerExchange exchange) throws Exception {
        if ("get".equalsIgnoreCase(exchange.getRequestMethod().toString())) {
            if ("/health".equals(exchange.getRequestPath())) {
                dealWithHealthInfo(exchange);
                return;
            } else if ("/health/alive".equals(exchange.getRequestPath())) {
                checkIfServiceIsAlive(exchange);
                return;
            } else if ("/health/ready".equals(exchange.getRequestPath())) {
                checkIfServiceIsReady(exchange);
                return;
            }
        }

        exchange.setStatusCode(400);
    }

    private void dealWithHealthInfo(HttpServerExchange exchange) {
        ObjectNode rootNode = JSON.createObjectNode();

        List<HealthResource> healthResourcesUp = healthResourceFactory.getHealthResources();
        Predicate<HealthResource> resourceSupportsServiceUp = healthResource -> healthResource.isUp().orElse(true);
        rootNode.put("status", State.checkState(healthResourcesUp.stream().allMatch(resourceSupportsServiceUp)).name());

        List<HealthResource> healthResources = healthResourceFactory.getHealthResources();
        for (HealthResource healthResource : healthResources) {
            if (!healthResource.canRender(exchange.getQueryParameters())) {
                continue;
            }

            if (healthResource.isList()) {
                ArrayNode arrayNode = JSON.createArrayNode();
                List<?> list = (List<?>) healthResource.resource();
                for (Object item : list) {
                    ObjectNode convertedNode = JSON.convertValue(item, ObjectNode.class);
                    arrayNode.add(convertedNode);
                }
                rootNode.set(healthResource.name(), arrayNode);

            } else {
                ObjectNode convertedNode = JSON.convertValue(healthResource.resource(), ObjectNode.class);
                rootNode.set(healthResource.name(), convertedNode);
            }
        }

        String payload;
        try {
            payload = JSON.writerWithDefaultPrettyPrinter().writeValueAsString(rootNode);
        } catch (JsonProcessingException e) {
            throw new UncheckedIOException(e);
        }

        exchange.setStatusCode(200);
        exchange.getResponseHeaders().put(Headers.CONTENT_TYPE, "application/json");
        exchange.getResponseSender().send(payload);
    }


    private void checkIfServiceIsAlive(HttpServerExchange exchange) {
        exchange.setStatusCode(StatusCodes.OK);
    }

    private void checkIfServiceIsReady(HttpServerExchange exchange) {
        List<HealthResource> healthResourcesUp = healthResourceFactory.getHealthResources();
        // only resources that should take part in service readiness must be advised
        Predicate<HealthResource> resourceSupportsServiceUp = healthResource -> healthResource.isUp().orElse(true);
        boolean isHealthy = healthResourcesUp.stream().allMatch(resourceSupportsServiceUp);
        int statusCode = isHealthy ? StatusCodes.OK : StatusCodes.SERVICE_UNAVAILABLE;
        exchange.setStatusCode(statusCode);
    }

    enum State {
        UP,
        DOWN;

        static State checkState(boolean isUp) {
            return isUp ? UP : DOWN;
        }
    }
}
