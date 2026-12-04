package io.descoped.dc.core.executor;

import io.descoped.dc.api.Specification;
import io.descoped.dc.api.plan.Compilation;
import io.descoped.dc.api.plan.Diagnostic;
import io.descoped.dc.api.plan.ModelChecks;
import io.descoped.dc.api.plan.Plan;
import io.descoped.dc.api.plan.Plans;
import io.descoped.dc.core.compile.CompiledModel;
import io.descoped.dc.core.compile.CompiledPlan;
import io.descoped.dc.core.lower.LoweredSpecification;
import io.descoped.dc.core.lower.Lowering;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * The check of a specification: both passes of its compile, {@link Plans#compile(Specification)} and then core's
 * compile of the plan (its expressions, its queries, the specification's headers and variables), and nothing else.
 * A specification given as its model ({@link io.descoped.dc.api.model.Specification}) is first checked
 * ({@link ModelChecks}) and lowered to the nodes the engine runs, and only nodes the lowering gives are compiled. The
 * check builds no worker, opens no topic, makes no HTTP client and resolves no processor or certificate bundle, so it
 * can be run on any specification, as often as wanted. {@link Worker.WorkerBuilder#build()} runs the same check and
 * refuses a specification it finds an error in, so a specification the check accepts is never refused by
 * {@code build()} for a diagnostic.
 * <p>
 * The diagnostics come in two parts, each with addresses of its own kind: those of the model
 * ({@link #modelDiagnostics()}: the checks on the model and the lowering), whose addresses name the functions, steps
 * and parts of the model, and those of the compile ({@link #compileDiagnostics()}), whose addresses name the steps and
 * fields of the engine's nodes.
 * <p>
 * The check of a model follows the development switch {@code dc.engine}: at {@code model} it is the compile of the
 * model for the engine that runs the model ({@link CompiledModel}): the checks on the model, the limits of dc and the
 * texts and queries of a run, with no lowering, no node and no plan. Every diagnostic is then one of the model, with
 * an address in the model's terms, also those of the texts and queries; the compile has none of its own.
 */
public final class SpecificationCheck {

    private final Specification specification;
    private final Plan plan;
    private final CompiledPlan compiled;
    private final CompiledModel compiledModel;
    private final List<Diagnostic> modelDiagnostics;
    private final List<Diagnostic> compileDiagnostics;
    private final List<Diagnostic> diagnostics;

    private SpecificationCheck(Specification specification, Plan plan, CompiledPlan compiled,
                               List<Diagnostic> modelDiagnostics, List<Diagnostic> compileDiagnostics) {
        this(specification, plan, compiled, null, modelDiagnostics, compileDiagnostics);
    }

    private SpecificationCheck(Specification specification, Plan plan, CompiledPlan compiled,
                               CompiledModel compiledModel, List<Diagnostic> modelDiagnostics,
                               List<Diagnostic> compileDiagnostics) {
        this.specification = specification;
        this.plan = plan;
        this.compiled = compiled;
        this.compiledModel = compiledModel;
        this.modelDiagnostics = List.copyOf(modelDiagnostics);
        this.compileDiagnostics = List.copyOf(compileDiagnostics);
        List<Diagnostic> all = new ArrayList<>(modelDiagnostics);
        all.addAll(compileDiagnostics);
        this.diagnostics = List.copyOf(all);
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
        return compile(specification, List.of());
    }

    /**
     * Checks the model of a specification: runs the checks on the model and lowers it to the engine's nodes, then
     * compiles the nodes as {@link #of(Specification)} does. The nodes are compiled only when the checks and the
     * lowering find no error, so such an error hides what the compile would find; their warnings come first. When the
     * development switch {@code dc.engine} is {@code model}, the check is the compile of the model instead
     * ({@link CompiledModel}): the checks, the limits of dc and the texts and queries, with the same codes and
     * messages, every address in the model's terms, and no lowering.
     *
     * @param model the model of the specification
     * @return the check
     * @throws NullPointerException  if the model is {@code null}
     * @throws IllegalStateException if the development switch names another engine
     */
    public static SpecificationCheck of(io.descoped.dc.api.model.Specification model) {
        Objects.requireNonNull(model, "model");
        if (EngineSwitch.runsTheModel()) {
            CompiledModel compiledModel = CompiledModel.compile(model);
            return new SpecificationCheck(null, null, null, compiledModel, compiledModel.diagnostics(), List.of());
        }
        LoweredSpecification lowered = Lowering.lower(model);
        if (lowered.hasErrors()) {
            return new SpecificationCheck(null, null, null, lowered.diagnostics(), List.of());
        }
        return compile(lowered.specification(), lowered.diagnostics());
    }

    private static SpecificationCheck compile(Specification specification, List<Diagnostic> modelDiagnostics) {
        Compilation compilation = Plans.compile(specification);
        if (compilation.hasErrors()) {
            return new SpecificationCheck(specification, null, null, modelDiagnostics, compilation.diagnostics());
        }
        CompiledPlan compiled = CompiledPlan.compile(compilation.plan());
        List<Diagnostic> diagnostics = new ArrayList<>(compilation.diagnostics());
        diagnostics.addAll(compiled.diagnostics());
        return new SpecificationCheck(specification, compilation.plan(), compiled, modelDiagnostics, diagnostics);
    }

    /**
     * Every diagnostic of the check: those of the model first ({@link #modelDiagnostics()}), then those of the
     * compile ({@link #compileDiagnostics()}).
     *
     * @return the diagnostics, empty when the specification has nothing to report
     */
    public List<Diagnostic> diagnostics() {
        return diagnostics;
    }

    /**
     * The diagnostics of the checks on the model and of its lowering, in that order, each in the order it found them.
     * Their addresses are in the model's terms: a function's id, the index path of a step through the steps of its
     * function, and the parts down to what is wrong, with the field the component of that part. A call path in an
     * address ends in the function the diagnostic is in.
     *
     * @return the diagnostics, empty for a check of nodes ({@link #of(Specification)}) and for a model that has
     * nothing to report
     */
    public List<Diagnostic> modelDiagnostics() {
        return modelDiagnostics;
    }

    /**
     * The diagnostics of both passes of the compile: those of the plan's compile first, then those of core's, each in
     * the order its pass found them. Their addresses are in the terms of the engine's nodes ({@link Plans}): a node's
     * fields, which the model of a specification does not have.
     *
     * @return the diagnostics, empty when the compile has nothing to report or did not run
     */
    public List<Diagnostic> compileDiagnostics() {
        return compileDiagnostics;
    }

    /**
     * Whether a diagnostic is an error, so that the specification does not run.
     *
     * @return {@code true} when one is
     */
    public boolean hasErrors() {
        return diagnostics.stream().anyMatch(Diagnostic::isError);
    }

    // the nodes that were compiled: the specification given, or the lowered model; null when the checks on the model
    // or the lowering found an error
    Specification specification() {
        return specification;
    }

    // the plan the worker runs; null when an earlier step found an error
    Plan plan() {
        return plan;
    }

    // what the run needs of the plan, compiled; null when an earlier step found an error
    CompiledPlan compiled() {
        return compiled;
    }

    // the compile of the model for the engine that runs it, its tables empty when it found an error; null for
    // today's engine
    CompiledModel compiledModel() {
        return compiledModel;
    }
}
