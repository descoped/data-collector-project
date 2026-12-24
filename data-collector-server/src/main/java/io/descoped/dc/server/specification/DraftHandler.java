package io.descoped.dc.server.specification;

import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.descoped.dc.api.draft.ApiDocument;
import io.descoped.dc.api.draft.ApiDocumentException;
import io.descoped.dc.api.draft.ApiDocumentReader;
import io.descoped.dc.server.JsonAnswers;
import io.undertow.server.HttpServerExchange;
import io.undertow.util.StatusCodes;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Comparator;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.ServiceConfigurationError;
import java.util.Set;

/**
 * The answers of {@code /specifications/draft}: the API document readers, and a document listed or drafted
 * ({@link SpecificationDrafting}). Neither the document nor the draft is logged, and a failure is told by its class
 * alone, since its message may hold text of the document.
 */
final class DraftHandler {

    private static final Logger LOG = LoggerFactory.getLogger(DraftHandler.class);
    // the name the reader and the diagnostics give the document
    private static final String DOCUMENT = "document";
    private static final String READER = "reader";
    private static final String RESOURCE = "resource";
    private static final Set<String> PARAMETERS = Set.of(READER, "service", RESOURCE, "id", "topic");
    private static final String FAILED = "The draft failed: ";

    private final int maxBodyBytes;

    DraftHandler(int maxBodyBytes) {
        this.maxBodyBytes = maxBodyBytes;
    }

    void readers(HttpServerExchange exchange) {
        ObjectNode answer = JsonAnswers.object();
        ArrayNode readers = answer.putArray("readers");
        try {
            SpecificationDrafting.readers().stream().sorted(Comparator.comparing(ApiDocumentReader::name))
                    .forEach(reader -> readers.addObject().put("name", reader.name()).put("title", reader.title()));
        } catch (RuntimeException | ServiceConfigurationError e) {
            failed(exchange, e);
            return;
        }
        JsonAnswers.send(exchange, StatusCodes.OK, answer);
    }

    // the query is read before the body
    void draft(HttpServerExchange exchange) {
        Map<String, Deque<String>> query = exchange.getQueryParameters();
        for (Map.Entry<String, Deque<String>> parameter : query.entrySet()) {
            if (!PARAMETERS.contains(parameter.getKey())) {
                refused(exchange, "The query parameters of a draft are reader, service, resource, id and topic");
                return;
            }
            if (!RESOURCE.equals(parameter.getKey()) && parameter.getValue().size() != 1) {
                refused(exchange, "Give the query parameter '" + parameter.getKey() + "' once");
                return;
            }
        }
        String id = one(query, "id") == null ? SpecificationDrafting.DEFAULT_ID : one(query, "id");
        String topic = one(query, "topic");
        if (!SpecificationDrafting.isId(id)) {
            refused(exchange, "id is a name: an ASCII letter or _, then ASCII letters, digits, _ and -");
            return;
        }
        if (topic != null && topic.isBlank()) {
            refused(exchange, "topic is blank");
            return;
        }
        List<String> resources = query.containsKey(RESOURCE) ? List.copyOf(query.get(RESOURCE)) : List.of();
        SpecificationBody.receiveBytes(exchange, maxBodyBytes, (received, body) -> draft(received, body,
                one(query, READER), one(query, "service"), resources, id, topic));
    }

    private void draft(HttpServerExchange exchange, byte[] body, String named, String service, List<String> resources,
                       String id, String topic) {
        try {
            ApiDocumentReader reader = reader(exchange, named, body);
            if (reader == null) {
                return;
            }
            ApiDocument document = document(exchange, body, service);
            if (document == null) {
                return;
            }
            ObjectNode answer = JsonAnswers.object();
            answer.put(READER, reader.name());
            if (resources.isEmpty()) {
                ArrayNode found = answer.putArray("resources");
                reader.resources(document).forEach(found::add);
            } else {
                SpecificationDrafting.Drafted drafted = SpecificationDrafting.draft(reader, document, resources,
                        id, topic);
                if (drafted.text() == null) {
                    JsonAnswers.message(exchange, StatusCodes.INTERNAL_SERVER_ERROR,
                            FAILED + "the specification cannot express what was drafted");
                    return;
                }
                answer.put("text", drafted.text());
                answer.set("warnings", DiagnosticsAnswer.array(drafted.warnings()));
                answer.set("diagnostics", DiagnosticsAnswer.array(drafted.diagnostics()));
            }
            JsonAnswers.send(exchange, StatusCodes.OK, answer);
        } catch (ApiDocumentException e) {
            // the reader's own words, which hold no text of the document
            refused(exchange, e.getMessage());
        } catch (RuntimeException | ServiceConfigurationError e) {
            failed(exchange, e);
        }
    }

    // the document, or null when the answer says what is wrong with the service given for it
    private static ApiDocument document(HttpServerExchange exchange, byte[] body, String service) {
        try {
            return new ApiDocument(DOCUMENT, body, service);
        } catch (IllegalArgumentException e) {
            refused(exchange, e.getMessage());
            return null;
        }
    }

    // the reader named, or the one that knows the document; null when the answer says why there is none
    private static ApiDocumentReader reader(HttpServerExchange exchange, String named, byte[] body) {
        List<ApiDocumentReader> readers = SpecificationDrafting.readers();
        List<String> names = readers.stream().map(ApiDocumentReader::name).sorted().toList();
        if (named != null) {
            for (ApiDocumentReader reader : readers) {
                if (reader.name().equals(named)) {
                    return reader;
                }
            }
            refused(exchange, "No API document reader has this name; the readers are " + names);
            return null;
        }
        List<ApiDocumentReader> reading = SpecificationDrafting.reading(readers, body);
        if (reading.size() != 1) {
            refused(exchange, (reading.isEmpty() ? "No API document reader recognizes the document" : "More than one"
                    + " API document reader recognizes the"
                    + " document") + "; name one with the query parameter reader, of " + names);
            return null;
        }
        return reading.getFirst();
    }

    private static String one(Map<String, Deque<String>> query, String name) {
        Deque<String> values = query.get(name);
        return values == null ? null : values.getFirst();
    }

    private static void refused(HttpServerExchange exchange, String message) {
        JsonAnswers.message(exchange, StatusCodes.BAD_REQUEST, message);
    }

    private static void failed(HttpServerExchange exchange, Throwable failure) {
        LOG.warn("A draft failed: {}", failure.getClass().getName());
        JsonAnswers.message(exchange, StatusCodes.INTERNAL_SERVER_ERROR, FAILED + failure.getClass().getName());
    }
}
