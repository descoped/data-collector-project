package io.descoped.dc.api.observer;

/**
 * A write to the content store.
 *
 * @param topic the topic
 * @param bytes the size of what is written, as the run gives it to the store, before the store encrypts or compresses
 *              it (not bytes on disk): the page document and its record, the entry's or the document's content; 0
 *              when positions are published
 */
public record ContentEvent(String topic, int bytes) {
}
