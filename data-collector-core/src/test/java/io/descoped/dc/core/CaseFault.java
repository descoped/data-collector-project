package io.descoped.dc.core;

/**
 * The one fault of a made-up case, or none. The first run of a case with a fault meets it; the resume after it runs
 * the same specification on the same topic and store, with a source that has no fault, to its end.
 *
 * @param kind  the kind of fault
 * @param at    where it hits: the index of a page, the position of an entry, the number of a request (from 1), or the
 *              entry limit, as the kind says
 * @param count a second number, as the kind says: how many times the source answers 503 before it answers otherwise,
 *              the level of a nested fetch (2 or 3), the status of a refusal, or which limit cuts the run (0 the
 *              specification's, 1 the worker's)
 */
record CaseFault(Kind kind, int at, int count) {

    /**
     * No fault.
     */
    static final CaseFault NONE = new CaseFault(Kind.NONE, 0, 0);

    /**
     * The kinds of fault.
     */
    enum Kind {
        /**
         * No fault.
         */
        NONE,
        /**
         * The page {@code at} answers 500, a status no {@code accept} takes.
         */
        PAGE_STATUS,
        /**
         * The document of the entry at {@code at} answers the status {@code count}, which its {@code accept} lines do
         * not take: 500, or 404 with a body its {@code when} refuses.
         */
        DOCUMENT_STATUS,
        /**
         * The nested fetch of level {@code count} of the entry at {@code at} answers 500.
         */
        NESTED_STATUS,
        /**
         * The document of the entry at {@code at} answers 404, which its {@code accept} lines take.
         */
        ACCEPTED_STATUS,
        /**
         * The request that has {@code retry while 503} (the page {@code at}, or the document of the entry at
         * {@code at}) answers 503 {@code count} times, then as it should.
         */
        RETRIED_TO_SUCCESS,
        /**
         * The same request answers 503 {@code count} times, then 500.
         */
        RETRIED_TO_FAILURE,
        /**
         * The page {@code at} answers a body that is not a document of its format.
         */
        NOT_A_DOCUMENT,
        /**
         * The page {@code at} answers without its items field (JSON pages split with jq only).
         */
        MISSING_ITEMS,
        /**
         * The entry at {@code at} has no field its key reads.
         */
        ITEM_WITHOUT_KEY,
        /**
         * Every document of the page {@code at} answers 500, so several items fail at once.
         */
        PAGE_OF_FAILURES,
        /**
         * The content store refuses the publish of the position {@code at}, and every publish after it.
         */
        STORE_REFUSES,
        /**
         * The worker is stopped when the source answers its request number {@code at}.
         */
        STOP,
        /**
         * An entry limit of {@code at} cuts the run: the specification's ({@code count} 0) or the worker's (1).
         */
        ENTRY_LIMIT,
        /**
         * The worker is stopped by the publish that holds the position {@code at}, which goes through; the document
         * of the entry before it answers {@code count} milliseconds late. When {@code at} is the first entry of a page
         * that is read ahead, its entries are done before the last entry of the page before it, which a stop then
         * meets with the stream a page past the last page mark, if the engine published them before that mark.
         */
        STOP_AT_PUBLISH
    }

    /**
     * Whether the case has a fault.
     *
     * @return whether it has
     */
    boolean any() {
        return kind != Kind.NONE;
    }

    @Override
    public String toString() {
        return kind == Kind.NONE ? "no fault" : kind + " at " + at + (count == 0 ? "" : " (" + count + ")");
    }
}
