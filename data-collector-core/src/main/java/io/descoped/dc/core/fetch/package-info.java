/**
 * The fetchers deployments give specifications, found by their names ({@link io.descoped.dc.core.fetch.FetcherProviders}).
 * The engine opens the fetchers a run names, calls them for each attempt of a request that names one, and closes them
 * when the run ends; every other request fetches through {@code http}, dc's own.
 */
package io.descoped.dc.core.fetch;
