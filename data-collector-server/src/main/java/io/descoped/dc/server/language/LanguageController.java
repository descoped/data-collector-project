package io.descoped.dc.server.language;

import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.descoped.dc.api.http.Request;
import io.descoped.dc.api.util.JsonParser;
import io.descoped.dc.application.spi.Controller;
import io.descoped.dc.core.language.LanguageFeatures;
import io.descoped.dc.dsl.language.Feature;
import io.descoped.dc.dsl.language.FeatureDocument;
import io.descoped.dc.dsl.language.Version;
import io.undertow.server.HttpServerExchange;
import io.undertow.util.Headers;

import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * Serves {@code /language}: the features of the specification language this server has, for tools. {@code GET
 * /language} lists them, the core, {@code api}, every query language and every provider of functions it loaded, each
 * with its version and the path of its document; {@code GET /language/<feature>/<version>} gives the document of one,
 * as {@link FeatureDocument} writes it. A feature or a version the server does not have is {@code 404}, with the
 * list. Nothing a request sends is shown in an answer.
 */
public class LanguageController implements Controller {

    private static final String LANGUAGE = "/language";
    private static final JsonParser JSON = JsonParser.createJsonParser();
    private static final String JSON_TYPE = "application/json";

    /**
     * Creates the controller.
     */
    public LanguageController() {
        // the features are read for each request: the providers are loaded once, by the engine
    }

    @Override
    public String contextPath() {
        return LANGUAGE;
    }

    @Override
    public Set<Request.Method> allowedMethods() {
        return Set.of(Request.Method.GET);
    }

    @Override
    public void handleRequest(HttpServerExchange exchange) {
        if (!"get".equalsIgnoreCase(exchange.getRequestMethod().toString())) {
            exchange.setStatusCode(400);
            return;
        }
        List<Feature> features = LanguageFeatures.installed().features();
        String path = exchange.getRequestPath();
        if (path.equals(LANGUAGE) || path.equals(LANGUAGE + "/")) {
            send(exchange, 200, JSON.toPrettyJSON(list(features)));
            return;
        }
        Optional<Feature> found = find(features, path.substring(LANGUAGE.length() + 1));
        if (found.isPresent()) {
            send(exchange, 200, FeatureDocument.json(found.get()));
            return;
        }
        ObjectNode missing = list(features);
        missing.put("message", "This server has no feature of that name and version: the features it has are"
                + " listed, each with the path of its document");
        send(exchange, 404, JSON.toPrettyJSON(missing));
    }

    // the feature a path names as <feature>/<version>; a version is the same written as 1 or 1.0
    private static Optional<Feature> find(List<Feature> features, String path) {
        String[] segments = path.split("/", -1);
        if (segments.length != 2) {
            return Optional.empty();
        }
        Version version;
        try {
            version = Version.parse(segments[1]);
        } catch (IllegalArgumentException e) {
            return Optional.empty();
        }
        return features.stream()
                .filter(feature -> feature.name().equals(segments[0]) && feature.version().equals(version))
                .findFirst();
    }

    private static ObjectNode list(List<Feature> features) {
        ObjectNode answer = JSON.createObjectNode();
        ArrayNode array = answer.putArray("features");
        for (Feature feature : features) {
            ObjectNode object = array.addObject();
            object.put("feature", feature.name());
            object.put("version", feature.version().written());
            object.put("kind", feature.kind().written());
            object.put("title", feature.title());
            object.put("document", LANGUAGE + "/" + feature.name() + "/" + feature.version().written());
        }
        return answer;
    }

    private static void send(HttpServerExchange exchange, int status, String json) {
        exchange.setStatusCode(status);
        exchange.getResponseHeaders().put(Headers.CONTENT_TYPE, JSON_TYPE);
        exchange.getResponseSender().send(json);
    }
}
