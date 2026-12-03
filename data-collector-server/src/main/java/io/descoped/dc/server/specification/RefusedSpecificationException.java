package io.descoped.dc.server.specification;

import io.descoped.dc.api.plan.Diagnostic;

import java.io.Serial;
import java.util.List;
import java.util.stream.Collectors;

/**
 * The server refuses a specification it was sent: it cannot be read, it does not compile, or it names what the server
 * does not have. It carries the diagnostics the answer lists, and has no cause: what the reader or the worker builder
 * threw may hold the text of the specification, so it is not kept.
 */
public class RefusedSpecificationException extends RuntimeException {

    @Serial
    private static final long serialVersionUID = 1L;

    // not serialized: the message names the codes
    private final transient List<Diagnostic> diagnostics;

    /**
     * Creates the exception.
     *
     * @param diagnostics the diagnostics, at least one of them an error
     */
    public RefusedSpecificationException(List<Diagnostic> diagnostics) {
        super("The specification is refused: " + diagnostics.stream().map(Diagnostic::code).collect(Collectors.joining(", ")));
        this.diagnostics = List.copyOf(diagnostics);
    }

    /**
     * Creates the exception with one diagnostic.
     *
     * @param diagnostic the diagnostic, an error
     */
    public RefusedSpecificationException(Diagnostic diagnostic) {
        this(List.of(diagnostic));
    }

    /**
     * The diagnostics, in the order they were found.
     *
     * @return the diagnostics
     */
    public List<Diagnostic> diagnostics() {
        return diagnostics;
    }
}
