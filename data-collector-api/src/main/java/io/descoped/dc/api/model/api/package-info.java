/**
 * The records of the words of the {@code api} feature: requests, feeds and their paging values, the steps of an answer
 * (items, each, call, store, process), queries, request bodies, the source and its limits, the fetcher of a request and
 * its signer. The other features build on these: a crawl, a journey and a login take their requests, fetchers, queries
 * and signers from here.
 * <p>
 * Like the root {@link io.descoped.dc.api.model}, a record checks only what it can know alone, and its {@code toString}
 * never shows text that may be a secret.
 * <p>
 * Stable: part of the plug-in API (semver from the first SDK release).
 */
package io.descoped.dc.api.model.api;
