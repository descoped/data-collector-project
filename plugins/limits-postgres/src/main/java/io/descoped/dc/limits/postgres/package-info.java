/**
 * The store of host state {@code postgres}: the host limiter's budgets and the leases of the instances of dc that share
 * them, in PostgreSQL. Not exported: the server finds it by name among the providers of
 * {@link io.descoped.dc.api.limits.HostStateStoreInitializer}.
 */
package io.descoped.dc.limits.postgres;
