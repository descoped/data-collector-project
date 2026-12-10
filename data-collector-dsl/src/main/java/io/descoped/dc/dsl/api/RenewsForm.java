package io.descoped.dc.dsl.api;

/**
 * How an answer writes when a budget renews, after <code>as</code>.
 */
public enum RenewsForm {
    /**
     * <code>seconds</code>: seconds from the answer.
     */
    SECONDS("seconds"),
    /**
     * <code>epoch seconds</code>: seconds since the epoch.
     */
    EPOCH_SECONDS("epoch seconds"),
    /**
     * <code>date</code>: an ISO 8601 or an HTTP date.
     */
    DATE("date");

    private final String words;

    RenewsForm(String words) {
        this.words = words;
    }

    /**
     * The words after <code>as</code>, as written.
     *
     * @return the words
     */
    public String words() {
        return words;
    }
}
