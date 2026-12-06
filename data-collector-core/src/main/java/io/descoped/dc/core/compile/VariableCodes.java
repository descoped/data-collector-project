package io.descoped.dc.core.compile;

/**
 * The codes of the check of the variables a run reads ({@code ModelVariables}): a read the run would fail on, found
 * before it runs. Each names the kind of finding; the diagnostic's address and field say where the variable is read.
 */
public final class VariableCodes {

    /**
     * A name is read where it is not seen: by an expression of a template or a value, a binding of a query or a name
     * alone (an argument of a call); also a {@code next} or a {@code stop} of a feed that reads a value no page has. A
     * function sees the parameters of the specification and its own, its paging value in a feed, and the key and the
     * variables of an item; nothing of its caller.
     */
    public static final String UNSET = "variable.unset";

    /**
     * The URL of a feed does not read its paging value, the name its {@code start} sets: every page would ask for the
     * same URL.
     */
    public static final String PAGING_UNREAD = "variable.paging-unread";

    /**
     * A value is given to the worker, or to a task, under a name that is not a parameter of the specification.
     */
    public static final String UNKNOWN_PARAMETER = "variable.unknown-parameter";

    /**
     * A value given for a parameter that does not read as the type of its default: a whole number for a default that
     * is one, {@code true} or {@code false} for a default that is a boolean.
     */
    public static final String PARAMETER_TYPE = "variable.parameter-type";

    private VariableCodes() {
    }
}
