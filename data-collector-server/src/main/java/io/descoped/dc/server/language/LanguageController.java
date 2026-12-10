package io.descoped.dc.server.language;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.descoped.dc.application.spi.Controller;
import io.descoped.dc.application.spi.HttpMethod;
import io.descoped.dc.core.language.LanguageFeatures;
import io.descoped.dc.dsl.language.Feature;
import io.descoped.dc.dsl.language.FeatureDocument;
import io.descoped.dc.dsl.language.Version;
import io.descoped.dc.server.PrettyJson;
import io.undertow.server.HttpServerExchange;
import io.undertow.util.Headers;

import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * Serves {@code /language}: the features of the specification language this server has, for tools. {@code GET
 * /language} lists them, the core, the domains ({@code api}, {@code crawl}, {@code journey}, {@code auth}), and every
 * query language, provider of functions or of signers, fetcher and connector it loaded, each with its version and the path of its document; {@code GET /language/<feature>/<version>} gives the document of the
 * version the server has, as {@link FeatureDocument} writes it, when that version reads a text written for the one
 * asked for ({@link LanguageFeatures#reading}): {@code /language/jq/1} on a server with {@code jq 1.2} gives the
 * {@code 1.2} document. A feature the server does not have, or a version it does not read, is {@code 404}, with the
 * list. Nothing a request sends is shown in an answer.
 */
public class LanguageController implements Controller {

    private static final ObjectMapper JSON = new ObjectMapper();

    private static final String LANGUAGE = "/language";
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
    public Set<HttpMethod> allowedMethods() {
        return Set.of(HttpMethod.GET);
    }

    @Override
    public void handleRequest(HttpServerExchange exchange) {
        if (!"get".equalsIgnoreCase(exchange.getRequestMethod().toString())) {
            exchange.setStatusCode(400);
            return;
        }
        LanguageFeatures features = LanguageFeatures.installed();
        String path = exchange.getRequestPath();
        if (path.equals(LANGUAGE) || path.equals(LANGUAGE + "/")) {
            send(exchange, 200, PrettyJson.of(list(features.features())));
            return;
        }
        Optional<Feature> found = find(features, path.substring(LANGUAGE.length() + 1));
        if (found.isPresent()) {
            send(exchange, 200, FeatureDocument.json(found.get()));
            return;
        }
        ObjectNode missing = list(features.features());
        missing.put("message", "This server has no feature of that name in a version that reads the one asked for:"
                + " the features it has are listed, each with the path of its document");
        send(exchange, 404, PrettyJson.of(missing));
    }

    // the feature a path names as <feature>/<version>, in the version the server has when that version reads the one
    // asked for, as conformance has it: the same major and the same or an earlier minor
    private static Optional<Feature> find(LanguageFeatures features, String path) {
        String[] segments = path.split("/", -1);
        if (segments.length != 2) {
            return Optional.empty();
        }
        Version asked;
        try {
            asked = Version.parse(segments[1]);
        } catch (IllegalArgumentException _) {
            return Optional.empty();
        }
        return features.reading(segments[0], asked);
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
