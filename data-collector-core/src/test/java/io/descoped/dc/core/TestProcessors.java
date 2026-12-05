package io.descoped.dc.core;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import io.descoped.dc.api.Processor;
import io.descoped.dc.api.http.Response;
import io.descoped.dc.api.util.JsonParser;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * The processors of this module's tests. A specification text names one by its class name, such as
 * {@code io.descoped.dc.core.TestProcessors$Recorder}, and a test registers its class on the worker.
 */
public final class TestProcessors {

    /**
     * The variable that {@link ReturnNextPagePosition} sets.
     */
    public static final String NEXT_POSITION = "nextPosition";

    /**
     * The variable that {@link Recorder} sets.
     */
    public static final String FROM_PROCESSOR = "fromProcessor";

    /**
     * The value that {@link Recorder} gives {@link #FROM_PROCESSOR}.
     */
    public static final String PROCESSED = "processed";

    private TestProcessors() {
    }

    /**
     * Sets {@code nextPosition} to the id of the last entry of a JSON list, plus one.
     */
    public static class ReturnNextPagePosition implements Processor {

        @Override
        public Map<String, Object> process(Input input) {
            return Map.of(NEXT_POSITION, nextPosition(input.response()));
        }

        static long nextPosition(Response response) {
            String body = new String(response.body(), StandardCharsets.UTF_8);
            ArrayNode nodeList = JsonParser.createJsonParser().fromJson(body, ArrayNode.class);
            JsonNode lastNode = nodeList.get(nodeList.size() - 1);
            return lastNode.get("id").asLong() + 1L;
        }
    }

    /**
     * Writes down the body of the response it is given and the names of the variables it sees, and sets
     * {@code fromProcessor} to {@code processed}.
     */
    public static class Recorder implements Processor {

        static final List<String> SEEN = new CopyOnWriteArrayList<>();

        // what the processor was given, in the order it was called
        static List<String> seen() {
            return List.copyOf(SEEN);
        }

        @Override
        public Map<String, Object> process(Input input) {
            seen(input.response(), input.variables());
            return Map.of(FROM_PROCESSOR, PROCESSED);
        }

        static void seen(Response response, Map<String, Object> variables) {
            SEEN.add("body " + (response == null ? null : new String(response.body(), StandardCharsets.UTF_8)));
            SEEN.add("variables " + new TreeSet<>(variables.keySet()));
        }
    }

    /**
     * Sets nothing; a test registers it on the worker.
     */
    public static class Registered implements Processor {

        @Override
        public Map<String, Object> process(Input input) {
            return Map.of();
        }

    }

    /**
     * Sets nothing; a test gives it as a provider's processor.
     */
    public static class Provided implements Processor {

        @Override
        public Map<String, Object> process(Input input) {
            return Map.of();
        }

    }
}
