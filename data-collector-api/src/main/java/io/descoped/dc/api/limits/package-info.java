/**
 * What dc keeps of each host between runs and restarts: the store of the host limiter's state
 * ({@link io.descoped.dc.api.limits.HostStateStore}), the state kept ({@link io.descoped.dc.api.limits.StoredHost},
 * with what was spent of each budget of units, {@link io.descoped.dc.api.limits.Spent})
 * and the versioned form a store keeps it in ({@link io.descoped.dc.api.limits.HostStateForm}), the budget of a host
 * that several instances of dc share ({@link io.descoped.dc.api.limits.Budget}, with the
 * {@link io.descoped.dc.api.limits.Lease}s of the instances, each with its
 * {@link io.descoped.dc.api.limits.Allotment}s of a host's units), and the providers of a store
 * ({@link io.descoped.dc.api.limits.HostStateStoreInitializer}).
 * <p>
 * Stable: part of the plug-in API (semver from the first SDK release).
 */
package io.descoped.dc.api.limits;
