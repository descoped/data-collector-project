package io.descoped.dc.api.content;

import io.descoped.rawdata.api.RawdataTopics;

/**
 * The names a topic of the content stream may have, the same in every content store: the rule of rawdata-client
 * ({@link RawdataTopics}), so a name one store takes is taken by every store, and a name never reaches a file path,
 * an SQL statement or an object name unchecked. dc keeps no copy of the rule: this is the one place dc names it.
 */
public final class ContentTopics {

    private ContentTopics() {
        // static methods only
    }

    /**
     * Whether a name is a topic name.
     *
     * @param topic the name
     * @return {@code true} if it is; {@code false} for {@code null}
     */
    public static boolean isValid(String topic) {
        return RawdataTopics.isValid(topic);
    }

    /**
     * Checks a topic name.
     *
     * @param topic the name
     * @return the name
     * @throws NullPointerException     if the name is null
     * @throws IllegalArgumentException if it is not a topic name; the message shows only the start of a long name
     */
    public static String requireValid(String topic) {
        return RawdataTopics.requireValid(topic);
    }
}
