package io.descoped.dc.dsl.syntax;

/**
 * What an <code>at most</code> line of a <code>limits</code> block counts: requests in flight at once, or requests in a second or a minute.
 */
public enum LimitKind {
    /**
     * <code>at once</code>: requests in flight at one time.
     */
    AT_ONCE("at once"),
    /**
     * <code>per second</code>: requests in a second.
     */
    PER_SECOND("per second"),
    /**
     * <code>per minute</code>: requests in a minute.
     */
    PER_MINUTE("per minute");

    private final String words;

    LimitKind(String words) {
        this.words = words;
    }

    /**
     * The words after the number, as written.
     *
     * @return the words
     */
    public String words() {
        return words;
    }
}
