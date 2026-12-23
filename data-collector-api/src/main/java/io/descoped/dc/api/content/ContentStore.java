package io.descoped.dc.api.content;

import io.descoped.dc.api.fetch.FetchInfo;

import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.Function;

/**
 * Where the engine buffers each position's documents and publishes them to a topic of the content stream. A
 * content store provider implements it.
 * <p>
 * Every store behaves the same from the caller's view; {@code ContentStoreContract} in data-collector-testutils is the
 * test of it, and every provider runs it. In short:
 * <ul>
 *     <li>A topic has a name the store takes ({@link #isTopic}): the rule is the store's own, as its backend has it.
 *     Another name is refused with an {@link IllegalArgumentException}, a missing one with a
 *     {@link NullPointerException}, wherever the store reads or writes the topic.</li>
 *     <li>A document is buffered under a position with a content key, in the order given; buffering a content key
 *     again replaces the content and adds a manifest entry. A missing position, content key or content is refused
 *     with a {@link NullPointerException}, and nothing is buffered; so is an entry without its request. A document or a
 *     page document without a request is a record dc writes itself: its manifest entry has the resource type
 *     {@code record}, and no URL, kind, size, SHA-256 or HTTP info. The content key {@value MetadataContent#CONTENT_KEY}
 *     is the store's own, for the manifest it writes at publish: a document under it is refused with an
 *     {@link IllegalArgumentException}, and nothing is buffered.</li>
 *     <li>{@link #publish} writes positions in the order given and drops their buffers. A position with nothing
 *     buffered, or named twice, is refused with an {@link IllegalArgumentException} before anything is written. A
 *     position that breaks the {@link #limits() limits} is refused when its write is checked: the writes before it
 *     are stored, and the buffers of every position of the publish are dropped.</li>
 *     <li>{@link #lastPosition} is the last position written to a topic, as soon as the publish returns; a page
 *     document moves the last position of the topic's page topic. What was written can be read again, from a store
 *     that keeps it, once the topic is closed ({@link #closeTopic}), and while it is written with
 *     {@link #last}, which gives the last message, and with the reads: from the first message to a position
 *     ({@link #read(String, String, BiConsumer)}), or between two messages, by their ids
 *     ({@link #read(String, UUID, UUID, Consumer)}). Each closes the topic's producer first, and gives each content
 *     as the store was given it. A store that keeps no content has no last message and cannot be read.</li>
 *     <li>{@link #read(String, UUID, int, Consumer)} reads a part of a topic after a message, and says whether it
 *     reached the topic's last message; it waits for nothing that is not there, so a store that keeps no content
 *     gives nothing and says the end was reached. {@link #encrypted()} says whether the store encrypts content.</li>
 *     <li>After {@link #close()}, reading the last position or a message, buffering and publishing throw a
 *     {@link ClosedContentStreamException}.</li>
 * </ul>
 */
public interface ContentStore extends AutoCloseable {

    /**
     * Locks a topic for the calling thread.
     *
     * @param topic the topic
     */
    void lock(String topic);

    /**
     * Unlocks a topic the calling thread locked.
     *
     * @param topic the topic
     */
    void unlock(String topic);

    /**
     * The content stream the store publishes to.
     *
     * @return the content stream
     */
    ContentStream contentStream();

    /**
     * The position of the last message published to a topic.
     *
     * @param topic the topic
     * @return the position, or {@code null} if the topic has none
     */
    String lastPosition(String topic);

    /**
     * The content keys buffered for a position.
     *
     * @param topic    the topic
     * @param position the position
     * @return the content keys, empty if nothing is buffered
     */
    Set<String> contentKeys(String topic, String position);

    /**
     * Publishes a message at once to the topic's page topic: a record dc writes itself under its key, a document
     * beside it under its own key, or both in one message. The record's manifest entry has the resource type
     * {@code record}; the document's has the resource type {@code page} with what dc records of its fetch, or
     * {@code record} when it has no fetch. A key without its content, or a content without its key, is refused with a
     * {@link NullPointerException}, and so is a message with neither, and nothing is written. A record and a document
     * under one key are refused with an {@link IllegalArgumentException}, and nothing is written.
     *
     * @param topic         the topic
     * @param position      the message's position
     * @param recordKey     the content key of the record, or {@code null} for none
     * @param recordContent the record, or {@code null} for none
     * @param contentKey    the content key of the document, or {@code null} for none
     * @param content       the document, or {@code null} for none
     * @param fetchInfo     what dc records of the fetch of the document, or {@code null} for a record dc writes itself
     */
    void addPaginationDocument(String topic, String position, String recordKey, byte[] recordContent,
                               String contentKey, byte[] content, FetchInfo fetchInfo);

    /**
     * Buffers a page entry's document under its position until the position is published.
     *
     * @param topic           the topic
     * @param position        the position
     * @param contentKey      the content key
     * @param content         the content
     * @param fetchInfo       what dc records of the fetch of the content
     * @param state           the state stored with the content
     */
    void bufferPaginationEntryDocument(String topic, String position, String contentKey, byte[] content, FetchInfo fetchInfo, Map<String, Object> state);

    /**
     * Buffers a document under its position until the position is published.
     *
     * @param topic           the topic
     * @param position        the position
     * @param contentKey      the content key
     * @param content         the content
     * @param fetchInfo       what dc records of the fetch of the content, or {@code null} for a record dc writes
     *                        itself
     */
    void bufferDocument(String topic, String position, String contentKey, byte[] content, FetchInfo fetchInfo);

    /**
     * Reads what a topic holds, from its first message to the message at a position, in the order of the stream, each
     * content as the store was given it (a store that encrypts decrypts it), the manifest of a position among them
     * ({@link MetadataContent#CONTENT_KEY}). The topic's producer is closed first, so that a store that shows a topic
     * only once it is closed shows all of it; the next write opens it again. One read of a topic runs at a time. A
     * crawl reads its page topic so when it resumes, and an earlier crawl's topics when it crawls again.
     *
     * @param topic    the topic
     * @param position the position of the last message read
     * @param each     given each message's position, and what gives its content under a content key, or {@code null}
     *                 when the message has none; to be asked while the message is being read only
     * @throws IllegalStateException        when the topic does not reach the position: no message comes in time, as
     *                                      from a store that keeps no content
     * @throws ClosedContentStreamException when the store is closed
     * @throws InterruptedException         when the thread is interrupted while it waits for a message
     */
    void read(String topic, String position, BiConsumer<String, Function<String, byte[]>> each)
            throws InterruptedException;

    /**
     * Gives the last message of a topic, as {@link #read(String, String, BiConsumer)} gives a message: the topic's
     * producer is closed first, so what was published is seen at once in every store, and each content is as the
     * store was given it (a store that encrypts decrypts it). A run reads the last record of its page topic so.
     *
     * @param topic the topic
     * @param each  given the last message, if the topic has one
     * @return {@code true} when the topic has a message; {@code false} when it has none, as a store that keeps no
     * content has none
     * @throws ClosedContentStreamException when the store is closed
     * @throws InterruptedException         when the thread is interrupted while it waits for the topic
     */
    boolean last(String topic, Consumer<StoredMessage> each) throws InterruptedException;

    /**
     * Reads the messages of a topic between two messages, by their ids, in the order of the stream: those after the
     * message {@code from}, to the message {@code to} and with it. The ids are UUIDv7 and ordered by
     * {@link io.descoped.dc.api.ids.TimeOrderedIds#ORDER}, as the stream is, so a message is found by its id even when
     * its position is in the topic more than once. The topic's producer is closed first, and each content is as the
     * store was given it, as {@link #read(String, String, BiConsumer)} gives them. One read of a topic runs at a time.
     *
     * @param topic the topic
     * @param from  the id of the message before the first one read, or {@code null} to read from the topic's first
     * @param to    the id of the last message read; the read is empty when it is {@code from}
     * @param each  given each message
     * @throws IllegalArgumentException     when {@code to} is before {@code from}
     * @throws IllegalStateException        when the topic has no message {@code to}: a message after it comes first,
     *                                      or no message comes in time, as from a store that keeps no content
     * @throws ClosedContentStreamException when the store is closed
     * @throws InterruptedException         when the thread is interrupted while it waits for a message
     */
    void read(String topic, UUID from, UUID to, Consumer<StoredMessage> each) throws InterruptedException;

    /**
     * Reads at most a number of the messages of a topic after a message, in the order of the stream: the reading a
     * person browses a topic with. It never waits at the topic's end: the read goes to the message that was the
     * topic's last when it started, at most, and what is published meanwhile is for a later read. As the other reads,
     * it closes the topic's producer first, gives each content as the store was given it, and one read of a topic
     * runs at a time.
     *
     * @param topic the topic
     * @param after the id of the message before the first one read, which need not be an id of the topic, or
     *              {@code null} to read from the topic's first; a UUIDv7, ordered by
     *              {@link io.descoped.dc.api.ids.TimeOrderedIds#ORDER}
     * @param limit the most messages to give, at least 1
     * @param each  given each message
     * @return {@code true} when the message that was the topic's last when the read started is given or is not after
     * {@code after}, also when the topic has no message, as every topic of a store that keeps no content
     * @throws IllegalArgumentException     when {@code limit} is less than 1, or {@code after} is not a UUIDv7
     * @throws IllegalStateException        when the topic has a last message that the read does not come to
     * @throws ClosedContentStreamException when the store is closed
     * @throws InterruptedException         when the thread is interrupted while it waits for the topic
     */
    boolean read(String topic, UUID after, int limit, Consumer<StoredMessage> each) throws InterruptedException;

    /**
     * Whether the store encrypts content at rest. A caller that would give content out as plain text decides by it.
     *
     * @return {@code true} when what the store keeps is encrypted
     */
    boolean encrypted();

    /**
     * Publishes the buffered content of positions to a topic, in the order given.
     *
     * @param topic    the topic
     * @param position the positions
     */
    void publish(String topic, String... position);

    /**
     * Drops the buffered content of positions without publishing it: a position that is already committed is never
     * written again (#71).
     *
     * @param topic    the topic
     * @param position the positions
     */
    void discard(String topic, String... position);

    /**
     * Drops the buffered content of every position of a topic that is not published, so that a later run never
     * publishes content of an earlier one (#72). A worker calls it when it ends.
     *
     * @param topic the topic
     */
    void discard(String topic);

    /**
     * Whether a name is a topic name of this store. The rule is the store's own, the one its backend has, so a store
     * for another backend takes the names that backend takes; dc assumes no rule of its own for it.
     *
     * @param topic the name
     * @return {@code true} if the store takes it; {@code false} for {@code null}
     */
    boolean isTopic(String topic);

    /**
     * Checks a topic name against the store's rule.
     *
     * @param topic the name
     * @return the name
     * @throws NullPointerException     if the name is null
     * @throws IllegalArgumentException if the store does not take it; the message shows no more than the start of the
     *                                  name
     */
    default String requireTopic(String topic) {
        Objects.requireNonNull(topic, "topic");
        if (!isTopic(topic)) {
            throw new IllegalArgumentException("Invalid topic name for the content store: '"
                    + (topic.length() > 100 ? topic.substring(0, 100) + "..." : topic) + "'");
        }
        return topic;
    }

    /**
     * The limits the store checks when it publishes: the longest position, and the most one write carries. A publish
     * that breaks them is refused with an {@link IllegalArgumentException}, the same in every store.
     *
     * @return the limits
     */
    ContentStoreLimits limits();

    /**
     * The store's health monitor.
     *
     * @return the monitor
     */
    HealthContentStreamMonitor monitor();

    /**
     * Closes a topic's producer.
     *
     * @param topic the topic
     */
    void closeTopic(String topic);

    /**
     * Whether the store is closed.
     *
     * @return {@code true} once closed
     */
    boolean isClosed();

    /**
     * Closes it, without a checked exception.
     */
    @Override
    void close();
}
