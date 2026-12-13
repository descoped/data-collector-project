package io.descoped.dc.api.content;

/**
 * The stream of topics a content store publishes to and reads from.
 */
public interface ContentStream extends AutoCloseable {

    /**
     * The position of the last message of a topic.
     *
     * @param topic the topic
     * @return the position, or {@code null} if the topic has none
     */
    String lastPosition(String topic);

    /**
     * The last message of a topic.
     *
     * @param topic the topic
     * @return the message, or {@code null} if the topic has none
     */
    ContentStreamBuffer lastMessage(String topic);

    /**
     * The producer of a topic.
     *
     * @param topic the topic
     * @return the producer
     */
    ContentStreamProducer producer(String topic);

    /**
     * A new consumer of a topic, from its start, which its caller owns and closes. Each call gives one of its own:
     * what one consumer receives, where it seeks and its close leave every other consumer of the topic as it was, so
     * a reader of the topic, such as a dump of it to files, never takes a message from a run that reads the topic
     * back.
     *
     * @param topic the topic
     * @return the consumer
     */
    ContentStreamConsumer consumer(String topic);

    /**
     * Closes a topic's producer and forgets it.
     *
     * @param topic the topic
     */
    void closeAndRemoveProducer(String topic);

    /**
     * Closes it, without a checked exception.
     */
    @Override
    void close();
}
