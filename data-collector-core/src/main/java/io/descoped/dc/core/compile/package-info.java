/**
 * What a run needs of a specification, compiled once when the worker is built, and the diagnostics of what in it does
 * not compile: the compile of the model ({@link io.descoped.dc.core.compile.CompiledModel}): the checks on the model,
 * the limits of dc ({@link io.descoped.dc.core.compile.LimitCodes}) and the texts and queries of a run. The checks of
 * a feature, with their codes, are in the feature's package ({@code api}, {@code crawl}, {@code journey},
 * {@code connector}), which the compile calls. The module does not export this package.
 */
package io.descoped.dc.core.compile;
