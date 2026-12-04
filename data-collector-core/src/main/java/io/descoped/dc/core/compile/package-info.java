/**
 * What a run needs of a specification, compiled once when the worker is built, and the diagnostics of what in it does
 * not compile. For today's engine, core's compile of a plan ({@link io.descoped.dc.core.compile.CompiledPlan}), which
 * runs after {@link io.descoped.dc.api.plan.Plans#compile(io.descoped.dc.api.Specification)}. For the engine that runs
 * the model, the compile of the model ({@link io.descoped.dc.core.compile.CompiledModel}): the checks on the model,
 * the limits of dc ({@link io.descoped.dc.core.compile.LimitCodes}) and the texts and queries of a run, with no node
 * and no plan. The module does not export this package.
 */
package io.descoped.dc.core.compile;
