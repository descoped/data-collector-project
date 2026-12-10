package io.descoped.dc.api.connector;

/**
 * The place of one entry in the stream, which a walk asked for ({@link WalkContext#expect}): what it stores there,
 * under content keys of its own, and when it is done. dc publishes the places in the order they were asked for, each
 * once every place before it is done, so a walk may fill and finish them in any order and on any thread. A place
 * that stores nothing is no message.
 * <p>
 * Nothing is stored once the place is done; a run that stops before then stores nothing of it.
 */
public interface StreamSlot {

    /**
     * The position of the entry.
     *
     * @return the position
     */
    String position();

    /**
     * Whether the place is at a position the walk asked for before in this run: such a place stores nothing, since dc
     * writes a position once in a pass, at its first place. The walk skips what it would fetch only to store here, such
     * as a file's content, and finishes the place.
     * <p>
     * A position a run before this one wrote in the pass, which a resumed run asks for again, is not repeated: dc
     * gives a place as it did then and does not write it twice, and the walk does what it did then, so the places it
     * asks for after it, such as the next parts of a document, are asked for again in the same order.
     *
     * @return whether the place repeats a position asked for before in this run
     */
    boolean repeated();

    /**
     * Stores the source's record of the entry, as an element of an answer: the manifest keeps the fetch of the answer
     * it is from.
     *
     * @param key  the content key, such as {@code item}
     * @param json the record, as the source gave it
     * @param from the answer it is from
     * @throws IllegalStateException    if the place is done
     * @throws IllegalArgumentException if the key is blank or the manifest's ({@code manifest.json}), or the answer
     *                                  is not one dc gave
     */
    void entry(String key, byte[] json, Answer from);

    /**
     * Stores a document as fetched: the body of an answer, with its fetch in the manifest.
     *
     * @param key    the content key, such as {@code content}
     * @param answer the answer, whose body is stored
     * @throws IllegalStateException    if the place is done
     * @throws IllegalArgumentException if the key is blank or the manifest's ({@code manifest.json}), or the answer
     *                                  is not one dc gave
     */
    void document(String key, Answer answer);

    /**
     * Stores a record the walk writes itself, of no request: {@code content-skipped}, {@code gone}.
     *
     * @param key  the content key
     * @param json the record
     * @throws IllegalStateException    if the place is done
     * @throws IllegalArgumentException if the key is blank or the manifest's ({@code manifest.json})
     */
    void record(String key, byte[] json);

    /**
     * Finishes the place: what it stored is published once every place before it is done. A second call does nothing.
     */
    void done();
}
