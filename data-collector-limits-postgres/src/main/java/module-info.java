/**
 * The store of host state {@code postgres}: the budgets of the host limiter and the leases of the instances of dc that
 * share them, in PostgreSQL, so several instances share one budget per host and egress. A plug-in on the store
 * interface of {@code io.descoped.dc.api.limits} alone; the server opens it by name
 * ({@code data.collector.limits.store=postgres}). The module exports nothing; the JDBC driver is found by
 * {@code java.sql} as a provider of {@link java.sql.Driver}.
 */
module io.descoped.dc.limits.postgres {

    requires io.descoped.dc.api;
    requires io.descoped.secrets.api;
    requires java.sql;
    requires org.slf4j;

    provides io.descoped.dc.api.limits.HostStateStoreInitializer
            with io.descoped.dc.limits.postgres.PostgresHostStateStoreInitializer;
}
