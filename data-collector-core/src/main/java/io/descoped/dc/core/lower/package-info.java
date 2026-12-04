/**
 * The lowering of the model of a specification ({@code io.descoped.dc.api.model}) to today's nodes
 * ({@code io.descoped.dc.api.node}): {@link io.descoped.dc.core.lower.Lowering} runs the checks of
 * {@link io.descoped.dc.api.plan.ModelChecks} on the model first, and gives the node tree the engine runs, or the
 * errors of the checks, or the diagnostics of what in the model the nodes cannot hold. The module does not export
 * this package.
 */
package io.descoped.dc.core.lower;
