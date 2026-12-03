/**
 * The plan of a specification: the specification expanded from its start function along its {@code execute} calls into
 * a tree of addressed steps ({@link io.descoped.dc.api.plan.Plans#compile(io.descoped.dc.api.Specification)}), the
 * address of a step ({@link io.descoped.dc.api.plan.StepAddress}) and the diagnostics of a compile
 * ({@link io.descoped.dc.api.plan.Diagnostic}). The engine runs the steps of a plan.
 */
package io.descoped.dc.api.plan;
