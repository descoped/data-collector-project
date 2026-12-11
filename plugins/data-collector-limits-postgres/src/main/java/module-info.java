/**
 * The store of host state {@code postgres}: the budgets of the host limiter and the leases of the instances of dc that
 * share them, in PostgreSQL, so several instances share one budget per host and egress. A plug-in on the store
 * interface of {@code io.descoped.dc.api.limits} alone; the server opens it by name
 * ({@code data.collector.limits.store=postgres}). The module exports nothing; the JDBC driver is a provider of
 * {@link java.sql.Driver}, which the module looks up itself: it finds dc's driver or one beside it in a plug-in's
 * folder.
 */
module io.descoped.dc.limits.postgres {

    requires io.descoped.dc.api;
    requires io.descoped.safe;
    requires io.descoped.secrets.api;
    requires java.sql;
    requires org.slf4j;

    uses java.sql.Driver;

    provides io.descoped.dc.api.limits.HostStateStoreInitializer
            with io.descoped.dc.limits.postgres.PostgresHostStateStoreInitializer;
}
