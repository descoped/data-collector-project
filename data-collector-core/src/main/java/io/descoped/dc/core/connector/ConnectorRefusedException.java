package io.descoped.dc.core.connector;

import io.descoped.dc.api.content.MetadataContent;
import io.descoped.dc.api.error.RunFailedException;

import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.Set;

/**
 * What a walk asked of dc that dc refuses ({@link ConnectorCodes}): the run fails with it. Its message has the code and
 * names what was refused by its kind, never a value: no URL, no header's value, no state. The rules themselves are
 * here, as plain checks, so the engine that runs a walk and its tests read one set.
 */
public final class ConnectorRefusedException extends RunFailedException {

    /**
     * The most places a batch holds: each walk record keeps a hash of each of its batch's positions.
     */
    public static final int MOST_IN_BATCH = 10_000;

    /**
     * The most characters of a part's key.
     */
    public static final int MOST_PART_CHARS = 200;

    /**
     * The most bytes of a part's state.
     */
    public static final int MOST_STATE_BYTES = 64 * 1024;

    /**
     * The most bytes of the changes of one commit.
     */
    public static final int MOST_COMMIT_BYTES = 1024 * 1024;

    @java.io.Serial
    private static final long serialVersionUID = 1L;

    private static final String THE_CONNECTOR = "The connector ";
    // the headers that carry a credential, and those the HTTP client sets itself
    private static final Set<String> REFUSED_HEADERS = Set.of("authorization", "proxy-authorization", "cookie",
            "host", "connection", "content-length", "content-type", "expect", "upgrade", "transfer-encoding", "te",
            "trailer");

    private final String code;

    private ConnectorRefusedException(String code, String message) {
        super(code + ": " + message);
        this.code = code;
    }

    /**
     * A refusal.
     *
     * @param code    the code, one of {@link ConnectorCodes}
     * @param message what was refused, without a value
     * @return the refusal
     */
    public static ConnectorRefusedException of(String code, String message) {
        return new ConnectorRefusedException(code, message);
    }

    /**
     * The code.
     *
     * @return the code
     */
    public String code() {
        return code;
    }

    /**
     * Refuses a header that would carry a credential, or that dc or the HTTP client sets itself: a {@code POST}'s
     * {@code Content-Type} is the one its ask gives with the body.
     *
     * @param connector the connector's id
     * @param name      the header's name
     * @param masked    whether the configuration masks the name
     * @throws ConnectorRefusedException with {@link ConnectorCodes#HEADER}
     */
    public static void requireHeader(String connector, String name, boolean masked) {
        if (masked || REFUSED_HEADERS.contains(name.toLowerCase(Locale.ROOT))) {
            throw of(ConnectorCodes.HEADER, THE_CONNECTOR + connector + " sends a request with the header " + name
                    + ", which would carry a credential or which dc or the HTTP client sets: a connector's credentials"
                    + " are its login's, and a post's content type is the one its ask declares with the body");
        }
    }

    /**
     * Refuses a part's key that is not 1 to {@value #MOST_PART_CHARS} printable ASCII characters with no space and no
     * {@code @}: a key is made of ids and hashes, since the page topic keeps it.
     *
     * @param connector the connector's id
     * @param part      the key
     * @throws ConnectorRefusedException with {@link ConnectorCodes#PART}
     */
    public static void requirePart(String connector, String part) {
        if (part.isEmpty() || part.length() > MOST_PART_CHARS
                || !part.chars().allMatch(c -> c > ' ' && c < 0x7f && c != '@')) {
            throw of(ConnectorCodes.PART, THE_CONNECTOR + connector + " commits a part whose key is not 1 to "
                    + MOST_PART_CHARS + " printable ASCII characters with no space and no @");
        }
    }

    /**
     * Refuses a part's state larger than {@value #MOST_STATE_BYTES} bytes.
     *
     * @param connector the connector's id
     * @param part      the part's key
     * @param state     the state
     * @return the size of the state in bytes
     * @throws ConnectorRefusedException with {@link ConnectorCodes#STATE}
     */
    public static int requireStateSize(String connector, String part, String state) {
        int size = state.getBytes(StandardCharsets.UTF_8).length;
        if (size > MOST_STATE_BYTES) {
            throw of(ConnectorCodes.STATE, THE_CONNECTOR + connector + " commits the part " + part + " with a"
                    + " state of " + size + " bytes, more than " + MOST_STATE_BYTES);
        }
        return size;
    }

    /**
     * Refuses a position that is blank or larger than the store's most.
     *
     * @param connector the connector's id
     * @param position  the position
     * @param most      the most bytes of a position
     * @throws ConnectorRefusedException with {@link ConnectorCodes#POSITION}
     */
    public static void requirePosition(String connector, String position, int most) {
        if (position.isBlank()) {
            throw of(ConnectorCodes.POSITION, THE_CONNECTOR + connector + " requests a slot at a blank position");
        }
        int size = position.getBytes(StandardCharsets.UTF_8).length;
        if (size > most) {
            throw of(ConnectorCodes.POSITION, THE_CONNECTOR + connector + " requests a slot at a position of "
                    + size + " bytes, more than the " + most + " the store keeps");
        }
    }

    /**
     * Refuses a content key that is blank or the manifest's, the store's own.
     *
     * @param connector the connector's id
     * @param key       the key
     * @throws IllegalArgumentException when the key is refused
     */
    public static void requireContentKey(String connector, String key) {
        if (key == null || key.isBlank() || MetadataContent.CONTENT_KEY.equals(key)) {
            throw new IllegalArgumentException(THE_CONNECTOR + connector + " stores under a content key that is"
                    + " blank or the store's own");
        }
    }
}
