/**
 * Embedding dc: the check of a specification ({@link io.descoped.dc.core.executor.SpecificationCheck}), the
 * {@link io.descoped.dc.core.executor.Worker} that runs one, with its builder, observers, status and failures, and the
 * dry run of one page ({@link io.descoped.dc.core.executor.DryRun}). An application reads a text into the model with
 * {@code io.descoped.dc.dsl.model}, and gives a worker a content store of the plug-in API
 * ({@code io.descoped.dc.api.content}).
 * <p>
 * Stable: part of the embedding API. From the first SDK release, a minor version only adds to it.
 */
package io.descoped.dc.core.executor;
