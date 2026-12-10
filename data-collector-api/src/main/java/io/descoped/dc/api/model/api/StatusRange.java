package io.descoped.dc.api.model.api;

/**
 * A range of HTTP status codes, both ends included. One code is the range from that code to itself.
 *
 * @param from the first code of the range
 * @param to   the last code of the range
 */
public record StatusRange(int from, int to) {

    private static final int MIN = 100;
    private static final int MAX = 599;

    /**
     * Creates the range.
     *
     * @param from the first code
     * @param to   the last code
     * @throws IllegalArgumentException if a code is not from 100 to 599, or the first code is larger than the last
     */
    public StatusRange {
        check(from, "from");
        check(to, "to");
        if (from > to) {
            throw new IllegalArgumentException("from " + from + " is larger than to " + to);
        }
    }

    // a status code is from 100 to 599; Retry checks its status here too
    static void check(int code, String what) {
        if (code < MIN || code > MAX) {
            throw new IllegalArgumentException(what + " is not a status code from " + MIN + " to " + MAX + ": " + code);
        }
    }
}
