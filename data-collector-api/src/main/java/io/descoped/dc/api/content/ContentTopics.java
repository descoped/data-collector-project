package io.descoped.dc.api.content;

import java.util.Objects;
import java.util.regex.Pattern;

/**
 * The names a topic of the content stream may have, the same in every content store: 1 to 100 of the characters
 * {@code A-Z a-z 0-9 _ . -}, starting with a letter or a digit. It is the rule of rawdata-client, so a name one store
 * takes is taken by every store, and a name never reaches a file path, an SQL statement or an object name unchecked.
 */
public final class ContentTopics {

    private static final int MAX_LENGTH = 100;
    private static final Pattern VALID = Pattern.compile("[A-Za-z0-9][A-Za-z0-9_.-]{0," + (MAX_LENGTH - 1) + "}");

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
        return topic != null && VALID.matcher(topic).matches();
    }

    /**
     * Checks a topic name.
     *
     * @param topic the name
     * @return the name
     * @throws NullPointerException     if the name is null
     * @throws IllegalArgumentException if it is not a topic name; the message shows at most its first
     *                                  {@value #MAX_LENGTH} characters
     */
    public static String requireValid(String topic) {
        Objects.requireNonNull(topic, "topic");
        if (!VALID.matcher(topic).matches()) {
            String shown = topic.length() > MAX_LENGTH ? topic.substring(0, MAX_LENGTH) + "..." : topic;
            throw new IllegalArgumentException("Invalid topic name (1-" + MAX_LENGTH
                    + " of A-Z a-z 0-9 _ . -, starting with a letter or digit): '" + shown + "'");
        }
        return topic;
    }
}
