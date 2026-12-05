package io.descoped.dc.core.compile;

/**
 * The codes of the check of the variables a run reads ({@code ModelVariables}): a read the run would fail on, found
 * before it runs. Each names the kind of finding; the diagnostic's address and field say where the variable is read.
 */
public final class VariableCodes {

    /**
     * A variable is read where a call path from the start function does not set it: by an expression of a template or
     * a value, a binding of a query, a {@code require} name, the cursor of a paginate, or an {@code until}, which sees
     * only the {@code next} values of its page.
     */
    public static final String UNSET = "variable.unset";

    private VariableCodes() {
    }
}
