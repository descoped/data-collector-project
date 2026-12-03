package io.descoped.dc.core.executor;

import io.descoped.dc.api.Specification;
import io.descoped.dc.api.plan.Compilation;
import io.descoped.dc.api.plan.Diagnostic;
import io.descoped.dc.api.plan.Plan;
import io.descoped.dc.api.plan.Plans;
import io.descoped.dc.core.compile.CompiledPlan;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * The check of a specification: both passes of its compile, {@link Plans#compile(Specification)} and then core's
 * compile of the plan (its expressions, its queries, the specification's headers and variables), and nothing else. It
 * builds no worker, opens no topic, makes no HTTP client and resolves no processor or certificate bundle, so it can be
 * run on any specification, as often as wanted. {@link Worker.WorkerBuilder#build()} runs the same check and refuses a
 * specification it finds an error in, so a specification the check accepts is never refused by {@code build()} for a
 * diagnostic.
 */
public final class SpecificationCheck {

    private final Plan plan;
    private final CompiledPlan compiled;
    private final List<Diagnostic> diagnostics;

    private SpecificationCheck(Plan plan, CompiledPlan compiled, List<Diagnostic> diagnostics) {
        this.plan = plan;
        this.compiled = compiled;
        this.diagnostics = List.copyOf(diagnostics);
    }

    /**
     * Checks a specification. The plan is compiled only when the first pass gives one, so an error of the first pass
     * hides what the second would find.
     *
     * @param specification the specification
     * @return the check
     * @throws NullPointerException if the specification is {@code null}
     */
    public static SpecificationCheck of(Specification specification) {
        Objects.requireNonNull(specification, "specification");
        Compilation compilation = Plans.compile(specification);
        if (compilation.hasErrors()) {
            return new SpecificationCheck(null, null, compilation.diagnostics());
        }
        CompiledPlan compiled = CompiledPlan.compile(compilation.plan());
        List<Diagnostic> diagnostics = new ArrayList<>(compilation.diagnostics());
        diagnostics.addAll(compiled.diagnostics());
        return new SpecificationCheck(compilation.plan(), compiled, diagnostics);
    }

    /**
     * The diagnostics of both passes: those of the plan's compile first, then those of core's, each in the order its
     * pass found them.
     *
     * @return the diagnostics, empty when the specification has nothing to report
     */
    public List<Diagnostic> diagnostics() {
        return diagnostics;
    }

    /**
     * Whether a diagnostic is an error, so that the specification does not run.
     *
     * @return {@code true} when one is
     */
    public boolean hasErrors() {
        return diagnostics.stream().anyMatch(Diagnostic::isError);
    }

    // the plan the worker runs; null when the first pass found an error
    Plan plan() {
        return plan;
    }

    // what the run needs of the plan, compiled; null when the first pass found an error
    CompiledPlan compiled() {
        return compiled;
    }
}
