package io.descoped.dc.server.topics;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.descoped.config.DynamicConfiguration;
import io.descoped.dc.api.content.ContentStore;
import io.descoped.dc.api.content.MetadataContent;
import io.descoped.dc.api.content.StoredMessage;
import io.descoped.dc.api.ids.TimeOrderedIds;
import io.descoped.dc.api.model.Specification;
import io.descoped.dc.core.executor.SpecificationCheck;
import io.descoped.dc.core.executor.Worker;
import io.descoped.dc.dsl.model.ReadResult;
import io.descoped.dc.dsl.model.SpecificationReader;
import io.descoped.dc.server.JsonAnswers;
import io.descoped.dc.server.RequestPaths;
import io.descoped.dc.server.base.spi.Controller;
import io.descoped.dc.server.base.spi.HttpMethod;
import io.descoped.dc.server.db.SequenceDbHelper;
import io.descoped.dc.server.specification.StoredSpecifications;
import io.descoped.dc.server.task.WorkerService;
import io.undertow.server.HttpServerExchange;
import io.undertow.util.Headers;
import io.undertow.util.HttpString;
import io.undertow.util.StatusCodes;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Serves {@code /topics}, the content of topics, read with a store of its own ({@link BrowseContentStoreComponent}):
 * <ul>
 *     <li>{@code GET /topics}: the topics the server knows: those of the tasks it has started since it started, the
 *     topics of the stored specifications that hold a message, and the topics an integrity check has an index of;</li>
 *     <li>{@code GET /topics/<topic>/messages}: the messages of a topic with the keys, types and sizes of their
 *     contents;</li>
 *     <li>{@code GET /topics/<topic>/messages/<id>/content/<key>}: the bytes of one content, always as a download,
 *     since a source's HTML must never run at the server's origin. Of a store that encrypts, only when the operator
 *     sets {@value #BROWSE_ENCRYPTED}.</li>
 * </ul>
 * Nothing of a topic's content is logged, and a failure to read is told by its class alone.
 */
public class TopicController implements Controller {

    /** The setting that lets the content of an encrypted store be read out as plain text. */
    public static final String BROWSE_ENCRYPTED = "data.collector.content.browse.encrypted";

    private static final Logger LOG = LoggerFactory.getLogger(TopicController.class);
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String MESSAGES = "messages";
    private static final int DEFAULT_LIMIT = 50;
    private static final int MOST_LIMIT = 200;
    private static final HttpString CONTENT_SECURITY_POLICY = new HttpString("Content-Security-Policy");
    private static final HttpString CONTENT_TYPE_OPTIONS = new HttpString("X-Content-Type-Options");

    private final DynamicConfiguration configuration;
    private final BrowseContentStoreComponent browse;
    private final WorkerService workerService;
    private final StoredSpecifications specifications;

    /**
     * Creates the controller.
     *
     * @param configuration the server's configuration
     * @param browse        the store the topics are read with
     * @param workerService the server's tasks
     */
    public TopicController(DynamicConfiguration configuration, BrowseContentStoreComponent browse,
                           WorkerService workerService) {
        this.configuration = configuration;
        this.browse = browse;
        this.workerService = workerService;
        this.specifications = new StoredSpecifications(configuration);
    }

    @Override
    public String contextPath() {
        return "/topics";
    }

    @Override
    public Set<HttpMethod> allowedMethods() {
        return Set.of(HttpMethod.GET);
    }

    @Override
    public void handleRequest(HttpServerExchange exchange) {
        List<String> path = RequestPaths.below(exchange);
        if (!"GET".equalsIgnoreCase(exchange.getRequestMethod().toString()) || path == null) {
            exchange.setStatusCode(StatusCodes.BAD_REQUEST);
            return;
        }
        try {
            if (path.isEmpty()) {
                topics(exchange);
            } else if (path.size() == 2 && MESSAGES.equals(path.get(1))) {
                messages(exchange, path.getFirst());
            } else if (path.size() == 5 && MESSAGES.equals(path.get(1)) && "content".equals(path.get(3))) {
                content(exchange, path.get(0), path.get(2), path.get(4));
            } else {
                exchange.setStatusCode(StatusCodes.BAD_REQUEST);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            failed(exchange, e);
        } catch (RuntimeException e) {
            failed(exchange, e);
        }
    }

    private void topics(HttpServerExchange exchange) throws InterruptedException {
        Set<String> names = new TreeSet<>(workerService.topics());
        SequenceDbHelper.topicDirectories(SequenceDbHelper.getSequenceDatabaseLocation(configuration))
                .forEach(directory -> names.add(String.valueOf(directory.getFileName())));
        addStored(names);
        ObjectNode answer = JsonAnswers.object();
        ArrayNode topics = answer.putArray("topics");
        names.forEach(name -> topics.addObject().put("name", name));
        JsonAnswers.send(exchange, StatusCodes.OK, answer);
    }

    // the topic of each stored specification, with the defaults of its parameters, when it holds a message; a text
    // that does not read, or whose topic cannot be filled in, names none
    private void addStored(Set<String> names) throws InterruptedException {
        for (StoredSpecifications.Entry entry : specifications.list()) {
            try {
                StoredSpecifications.Stored stored = specifications.read(entry.name()).orElse(null);
                if (stored == null) {
                    continue;
                }
                ReadResult read = SpecificationReader.read(entry.name(),
                        new String(stored.text(), StandardCharsets.UTF_8), SpecificationCheck.language());
                if (read.hasErrors()) {
                    continue;
                }
                Specification specification = read.specification();
                ContentStore store = browse.contentStore();
                String topic = Worker.topic(specification, Map.of(), configuration.asMap(), store);
                if (!names.contains(topic) && store.last(topic, message -> {
                })) {
                    names.add(topic);
                }
            } catch (RuntimeException e) {
                LOG.debug("The topic of a stored specification is not listed: {}", e.getClass().getName());
            }
        }
    }

    private void messages(HttpServerExchange exchange, String topic) throws InterruptedException {
        ContentStore store = browse.contentStore();
        if (refusedTopic(exchange, store, topic)) {
            return;
        }
        UUID after;
        int limit;
        try {
            after = after(exchange);
            limit = limit(exchange);
        } catch (IllegalArgumentException e) {
            JsonAnswers.message(exchange, StatusCodes.BAD_REQUEST, e.getMessage());
            return;
        }
        ObjectNode answer = JsonAnswers.object();
        answer.put("topic", topic);
        ArrayNode messages = answer.putArray(MESSAGES);
        AtomicReference<ObjectNode> last = new AtomicReference<>();
        store.last(topic, message -> {
            ObjectNode node = JsonAnswers.object();
            put(node, message);
            last.set(node);
        });
        boolean end = store.read(topic, after, limit, message -> {
            ObjectNode node = messages.addObject();
            put(node, message);
            contents(node.putArray("contents"), message);
        });
        answer.put("end", end);
        answer.set("last", last.get());
        answer.put("encrypted", store.encrypted());
        JsonAnswers.send(exchange, StatusCodes.OK, answer);
    }

    private static void put(ObjectNode node, StoredMessage message) {
        node.put("id", message.id().toString());
        node.put("position", message.position());
        node.put("timestamp", Instant.ofEpochMilli(TimeOrderedIds.timestamp(message.id())).toString());
    }

    // the contents the message's manifest lists, each key once, as it was written last
    private static void contents(ArrayNode contents, StoredMessage message) {
        byte[] manifest = message.content(MetadataContent.CONTENT_KEY);
        if (manifest == null) {
            return;
        }
        Map<String, JsonNode> byKey = new LinkedHashMap<>();
        try {
            for (JsonNode entry : JSON.readTree(manifest)) {
                JsonNode metadata = entry.path("metadata");
                if (metadata.hasNonNull("content-key")) {
                    byKey.put(metadata.get("content-key").asText(), metadata);
                }
            }
        } catch (IOException _) {
            // not a manifest a store of dc wrote: the message is listed without its contents
            return;
        }
        byKey.forEach((key, metadata) -> {
            ObjectNode content = contents.addObject();
            content.put("key", key);
            content.put("type", metadata.hasNonNull("content-type") ? metadata.get("content-type").asText() : null);
            content.put("bytes", metadata.path("content-length").asLong());
        });
    }

    private void content(HttpServerExchange exchange, String topic, String given, String key)
            throws InterruptedException {
        ContentStore store = browse.contentStore();
        if (refusedTopic(exchange, store, topic)) {
            return;
        }
        UUID id = id(given);
        if (id == null) {
            JsonAnswers.message(exchange, StatusCodes.BAD_REQUEST, "A message id is a UUIDv7");
            return;
        }
        int most;
        try {
            most = number(exchange, "bytes", Integer.MAX_VALUE, 0, Integer.MAX_VALUE);
        } catch (IllegalArgumentException e) {
            JsonAnswers.message(exchange, StatusCodes.BAD_REQUEST, e.getMessage());
            return;
        }
        // fail closed: what is stored encrypted, a journey's login session among it, is given out as plain text only
        // when the operator says so
        if (store.encrypted()
                && !Boolean.parseBoolean(configuration.find(BROWSE_ENCRYPTED).orElse(null))) {
            JsonAnswers.message(exchange, StatusCodes.FORBIDDEN, "The content store encrypts its content: set "
                    + BROWSE_ENCRYPTED + " to true to read it here");
            return;
        }
        AtomicReference<byte[]> content = new AtomicReference<>();
        store.read(topic, MessageBounds.before(id), 1, message -> {
            if (id.equals(message.id())) {
                content.set(message.content(key));
            }
        });
        byte[] bytes = content.get();
        if (bytes == null) {
            JsonAnswers.message(exchange, StatusCodes.NOT_FOUND, "The topic has no message with that id and content "
                    + "key");
            return;
        }
        exchange.setStatusCode(StatusCodes.OK);
        exchange.getResponseHeaders().put(Headers.CONTENT_TYPE, "application/octet-stream");
        exchange.getResponseHeaders().put(CONTENT_TYPE_OPTIONS, "nosniff");
        exchange.getResponseHeaders().put(CONTENT_SECURITY_POLICY, "sandbox");
        exchange.getResponseHeaders().put(Headers.CONTENT_DISPOSITION, "attachment");
        exchange.getResponseSender().send(ByteBuffer.wrap(bytes, 0, Math.min(most, bytes.length)));
    }

    // a name the store does not take is refused before anything is read
    private static boolean refusedTopic(HttpServerExchange exchange, ContentStore store, String topic) {
        if (store.isTopic(topic)) {
            return false;
        }
        JsonAnswers.message(exchange, StatusCodes.BAD_REQUEST, "Not a topic name of the content store");
        return true;
    }

    // where the read starts: after the later of the message after and the time since
    private static UUID after(HttpServerExchange exchange) {
        UUID after = null;
        String given = parameter(exchange, "after");
        if (given != null) {
            after = id(given);
            if (after == null) {
                throw new IllegalArgumentException("after is a message id, a UUIDv7");
            }
        }
        String since = parameter(exchange, "since");
        if (since == null) {
            return after;
        }
        UUID bound;
        try {
            bound = MessageBounds.before(Instant.parse(since));
        } catch (DateTimeParseException | ArithmeticException _) {
            throw new IllegalArgumentException("since is an instant, such as 2026-12-23T10:15:00Z");
        }
        if (after == null || (bound != null && TimeOrderedIds.ORDER.compare(bound, after) > 0)) {
            return bound;
        }
        return after;
    }

    private static int limit(HttpServerExchange exchange) {
        return number(exchange, "limit", DEFAULT_LIMIT, 1, MOST_LIMIT);
    }

    private static int number(HttpServerExchange exchange, String name, int otherwise, int least, int most) {
        String given = parameter(exchange, name);
        if (given == null) {
            return otherwise;
        }
        try {
            int number = Integer.parseInt(given);
            if (number >= least && number <= most) {
                return number;
            }
        } catch (NumberFormatException _) {
            // as below
        }
        throw new IllegalArgumentException(name + " is a whole number from " + least + " to " + most);
    }

    private static String parameter(HttpServerExchange exchange, String name) {
        Deque<String> values = exchange.getQueryParameters().get(name);
        if (values == null) {
            return null;
        }
        if (values.size() != 1) {
            throw new IllegalArgumentException("Give the query parameter '" + name + "' once");
        }
        return values.getFirst();
    }

    // the id of a text, or null when it is not a time-ordered one
    private static UUID id(String text) {
        try {
            UUID id = UUID.fromString(text);
            return MessageBounds.isTimeOrdered(id) ? id : null;
        } catch (IllegalArgumentException _) {
            return null;
        }
    }

    // by the class alone: the message of a failure may hold text of the content or of the configuration
    private static void failed(HttpServerExchange exchange, Exception failure) {
        String name = failure.getClass().getName();
        LOG.warn("A topic cannot be read: {}", name);
        JsonAnswers.message(exchange, StatusCodes.INTERNAL_SERVER_ERROR, "The topic cannot be read: " + name);
    }
}
