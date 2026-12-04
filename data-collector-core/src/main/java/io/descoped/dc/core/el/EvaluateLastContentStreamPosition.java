package io.descoped.dc.core.el;

import io.descoped.dc.api.content.ContentStore;
import io.descoped.dc.api.context.ExecutionContext;
import io.descoped.dc.core.observer.EngineObservers;

import java.util.function.BiConsumer;
import java.util.function.Supplier;

/**
 * Reads the last position of the specification's topic from the content store, and tells the engine observers
 * ({@code positionRead}).
 */
public class EvaluateLastContentStreamPosition {

    // the topic, the content store and the listener of a position read, each read when a position is asked for
    private final Supplier<String> topic;
    private final Supplier<ContentStore> contentStore;
    private final BiConsumer<String, String> positionRead;

    /**
     * Creates the evaluator.
     *
     * @param context the context, with the topic in its state ({@code global.topic}) and the content store in its
     *                services
     */
    public EvaluateLastContentStreamPosition(ExecutionContext context) {
        this.topic = () -> context.state("global.topic");
        this.contentStore = () -> context.services().get(ContentStore.class);
        this.positionRead = (readTopic, lastPosition) ->
                EngineObservers.instance().positionRead(EngineObservers.positionEvent(context, readTopic, lastPosition));
    }

    /**
     * Creates the evaluator of a topic in a content store.
     *
     * @param topic        the topic, or {@code null} when there is none, which a read refuses
     * @param contentStore the content store, or {@code null} when there is none, which a read refuses
     * @param positionRead told of each position read: the topic read and its last position
     */
    public EvaluateLastContentStreamPosition(String topic, ContentStore contentStore,
                                             BiConsumer<String, String> positionRead) {
        this.topic = () -> topic;
        this.contentStore = () -> contentStore;
        this.positionRead = positionRead;
    }

    /**
     * The last position of the topic's page topic ({@code <topic>-pages}).
     *
     * @return the position, or {@code null} if the topic has none
     * @throws EvaluationException if the topic is not set or the content store is absent or closed
     */
    public String getLastPagePosition() {
        String readTopic = topic.get();
        checkIfTopicIsNull(readTopic);
        return getLastPositionForTopic(readTopic + "-pages");
    }

    /**
     * The last position of the topic.
     *
     * @return the position, or {@code null} if the topic has none
     * @throws EvaluationException if the topic is not set or the content store is absent or closed
     */
    public String getLastPosition() {
        String readTopic = topic.get();
        checkIfTopicIsNull(readTopic);
        return getLastPositionForTopic(readTopic);
    }

    private void checkIfTopicIsNull(String topic) {
        if (topic == null || "".equals(topic)) {
            throw new EvaluationException("Topic is null!");
        }

    }

    private String getLastPositionForTopic(String readTopic) {
        try {
            ContentStore store = contentStore.get();
            if (store == null || store.isClosed()) {
                throw new EvaluationException("ContentStore is null or closed!");
            }
            /*
             * This call will trigger content-store to seek for lastPosition the first time.
             * The GCS Provider scans all avro segments in bucket in order to resolves lastPosition, which takes unkown amount of time.
             * It is i,portant that we only invoke get lastPosition once during initialization.
             */
            String lastPosition = store.lastPosition(readTopic);

            positionRead.accept(readTopic, lastPosition);

            return lastPosition;

        } catch (RuntimeException e) {
            throw e;
        } catch (Exception e) {
            throw new EvaluationException(e);
        }
    }
}
