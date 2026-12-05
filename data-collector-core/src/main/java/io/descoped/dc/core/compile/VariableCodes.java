package io.descoped.dc.core.compile;

/**
 * The codes of the check of the variables a run reads ({@code ModelVariables}): a read the run would fail on, found
 * before it runs. Each names the kind of finding; the diagnostic's address and field say where the variable is read.
 */
public final class VariableCodes {

    /**
     * A variable is read where a call path from the start function does not set it: by an expression of a template or
     * a value, a binding of a query or a {@code require} name; also a {@code next} or a {@code stop} of a feed that
     * reads a value no page has.
     */
    public static final String UNSET = "variable.unset";

    /**
     * The URL of a feed does not read its paging value, the name its {@code start} sets: every page would ask for the
     * same URL.
     */
    public static final String PAGING_UNREAD = "variable.paging-unread";

    private VariableCodes() {
    }
}
