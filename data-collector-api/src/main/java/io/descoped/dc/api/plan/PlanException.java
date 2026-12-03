package io.descoped.dc.api.plan;

import java.io.Serial;
import java.util.List;
import java.util.stream.Collectors;

/**
 * A specification that does not compile: it carries the diagnostics of the compile, and its message lists them, one
 * per line.
 */
public class PlanException extends RuntimeException {

    @Serial
    private static final long serialVersionUID = 1L;

    // not serialized: the message lists the diagnostics
    private final transient List<Diagnostic> diagnostics;

    /**
     * Creates the exception.
     *
     * @param diagnostics the diagnostics of the compile
     */
    public PlanException(List<Diagnostic> diagnostics) {
        super(message(diagnostics));
        this.diagnostics = List.copyOf(diagnostics);
    }

    /**
     * The diagnostics of the compile, in the order the compile found them.
     *
     * @return the diagnostics
     */
    public List<Diagnostic> diagnostics() {
        return diagnostics;
    }

    // one line for each diagnostic: the code, the address (and field) and the message
    private static String message(List<Diagnostic> diagnostics) {
        return "The specification does not compile:\n" + diagnostics.stream()
                .map(diagnostic -> diagnostic.code() + " "
                        + (diagnostic.address() == null ? "(specification)" : diagnostic.address().toString())
                        + (diagnostic.field() == null ? "" : " (" + diagnostic.field() + ")")
                        + ": " + diagnostic.message())
                .collect(Collectors.joining("\n"));
    }
}
