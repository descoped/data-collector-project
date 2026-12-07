package io.descoped.dc.application.controller;

import io.descoped.dc.application.spi.HttpMethod;
import io.undertow.server.HttpServerExchange;
import io.undertow.util.StatusCodes;
import org.junit.jupiter.api.Test;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PathParserTest {

    private static final Logger LOG = LoggerFactory.getLogger(PathParserTest.class);

    @Test
    void parsePath() {
        String template = "/a/{b}/c";

        PathParser pathParser = PathParser.create(template);

        {
            PathBindings pathBindings = pathParser.path("/a/1/c");
            assertEquals(3, pathBindings.request().size());
            Map<String, String> variables = pathBindings.extractVariables();
            assertTrue(variables.containsKey("b"), "Unresolved parameter b");
            assertEquals("1", variables.get("b"));
        }

        {
            String uuid = UUID.randomUUID().toString();
            PathBindings pathBindings = pathParser.path(String.format("/a/%s/c", uuid));
            assertEquals(3, pathBindings.request().size());
            Map<String, String> variables = pathBindings.extractVariables();
            assertTrue(variables.containsKey("b"), "Unresolved variable 'b'");
            assertEquals(uuid, variables.get("b"));
        }

        {
            PathBindings pathBindings = pathParser.path("/a/a-05_b#$/c");
            assertEquals(3, pathBindings.request().size());
            Map<String, String> variables = pathBindings.extractVariables();
            assertTrue(variables.containsKey("b"), "Unresolved variable 'b'");
            assertEquals("a-05_b#$", variables.get("b"));
        }
    }

    @Test
    void thatPathBindingsSatisfiesRequest() {
        String template = "/check-integrity/{topic}/full";

        PathParser pathParser = PathParser.create(template);

        {
            PathBindings pathBindings = pathParser.path("/check-integrity");
            assertEquals(1, pathBindings.length());
            assertTrue(pathBindings.isSatisfied(), "Invalid path");
        }

        {
            PathBindings pathBindings = pathParser.path("/check-integrity/some-topic");
            assertEquals(2, pathBindings.length());
            assertTrue(pathBindings.isSatisfied(), "Invalid path");
            Map<String, String> variables = pathBindings.extractVariables();
            assertEquals("some-topic", variables.get("topic"));
        }

        {
            PathBindings pathBindings = pathParser.path("/check-integrity/some-topic/full");
            assertEquals(3, pathBindings.length());
            assertTrue(pathBindings.isSatisfied(), "Invalid path");
            Map<String, String> variables = pathBindings.extractVariables();
            assertEquals("some-topic", variables.get("topic"));
        }

        {
            PathBindings pathBindings = pathParser.path("/check-integrity/some-topic/less");
            assertEquals(3, pathBindings.length());
            assertFalse(pathBindings.isSatisfied(), "Invalid path");
            Map<String, String> variables = pathBindings.extractVariables();
            assertEquals("some-topic", variables.get("topic"));
        }
    }

    @Test
    void pathDispatcher() {
        PathDispatcher pathDispatcher = PathDispatcher.create();

        pathDispatcher.bind("/check-integrity", HttpMethod.GET, this::handleCheckIntegrity);
        pathDispatcher.bind("/check-integrity/{topic}/full", HttpMethod.GET, this::handleFullSummary);
        pathDispatcher.bind("/check-integrity/{topic}", HttpMethod.GET, this::handleCheckIntegrityTopic);
        pathDispatcher.bind("/check-integrity/{foo}", HttpMethod.PUT, this::handleCheckIntegrityTopic);
        pathDispatcher.bind("/check-integrity/{topic}", HttpMethod.DELETE, this::handleDeleteCheckIntegrityTopic);
        pathDispatcher.dispatchHandlers().forEach((key, value) -> LOG.trace("{}", key));

        HttpServerExchange mockExchange = new HttpServerExchange(null);
        assertEquals(true, pathDispatcher.dispatch("/check-integrity", HttpMethod.GET, mockExchange).outcome().get("INVOKED"));
        assertEquals(true, pathDispatcher.dispatch("/check-integrity/some-topic", HttpMethod.GET, mockExchange).outcome().get("INVOKED"));
        assertEquals(true, pathDispatcher.dispatch("/check-integrity/some-topic", HttpMethod.DELETE, mockExchange).outcome().get("INVOKED"));
        assertEquals(true, pathDispatcher.dispatch("/check-integrity/put-topic", HttpMethod.PUT, mockExchange).outcome().get("INVOKED"));
        assertEquals(true, pathDispatcher.dispatch("/check-integrity/another-topic/full", HttpMethod.GET, mockExchange).outcome().get("INVOKED"));
    }

    private int handleCheckIntegrity(PathHandler pathHandler) {
        LOG.trace("handleCheckIntegrity invoked: {}", pathHandler.parameters());
        pathHandler.outcome().put("INVOKED", true);
        return StatusCodes.OK;
    }

    private int handleCheckIntegrityTopic(PathHandler pathHandler) {
        LOG.trace("handleCheckIntegrityTopic invoked: {}", pathHandler.parameters());
        pathHandler.outcome().put("INVOKED", true);
        return StatusCodes.OK;
    }

    private int handleDeleteCheckIntegrityTopic(PathHandler pathHandler) {
        LOG.trace("handleDeleteCheckIntegrityTopic invoked: {}", pathHandler.parameters());
        pathHandler.outcome().put("INVOKED", true);
        return StatusCodes.OK;
    }

    private int handleFullSummary(PathHandler pathHandler) {
        LOG.trace("handleFullSummary invoked: {}", pathHandler.parameters());
        pathHandler.outcome().put("INVOKED", true);
        return StatusCodes.OK;
    }

}
