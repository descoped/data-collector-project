/**
 * The service interface of the query languages of specifications: {@link io.descoped.dc.api.query.QueryLanguage},
 * found by its name, which compiles a query's text ({@link io.descoped.dc.api.query.CompiledQuery}), splits a document
 * into items, gives one value with its type and writes an item as bytes. The engine, which checks, compiles and runs the
 * queries, is in data-collector-core; {@code jq}, {@code xpath} and {@code regex} are its providers, {@code css} is the
 * provider of data-collector-query-css.
 * <p>
 * Stable: part of the plug-in API (semver from the first SDK release).
 */
package io.descoped.dc.api.query;
