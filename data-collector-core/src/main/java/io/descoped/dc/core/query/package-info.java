/**
 * The queries of specifications: the query languages dc has, found by their names among the providers of
 * {@link io.descoped.dc.api.query.QueryLanguage} ({@link io.descoped.dc.core.query.QueryLanguages}), with the
 * providers of {@code jq}, {@code xpath} and {@code regex}; the queries of a run compiled once and kept in
 * {@link io.descoped.dc.core.query.CompiledQueries}; the bindings that give a query the values of the run's variables
 * ({@link io.descoped.dc.core.query.QueryBindings}); and the codes of a query the compile refuses
 * ({@link io.descoped.dc.core.query.QueryCodes}). The module does not export this package.
 */
package io.descoped.dc.core.query;
