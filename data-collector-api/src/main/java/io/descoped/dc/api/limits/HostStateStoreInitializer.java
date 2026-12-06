package io.descoped.dc.api.limits;

import io.descoped.service.provider.api.ProviderInitializer;

/**
 * The service interface of a provider of a {@link HostStateStore}: it opens a store from the configuration, by the
 * name of its {@code ProviderName} ({@code data.collector.limits.store}, such as {@code postgres}). A provider only
 * stores: what the records mean is the host limiter's. The server opens its own store, {@code local} (LMDB), when the
 * setting names no other. A provider registers with {@code provides} in its {@code module-info} and in
 * {@code META-INF/services}, and is a runtime dependency of the server, never {@code requires}d.
 * <p>
 * A store that cannot be opened throws: the server does not start without the store it was told to use. A secret the
 * store needs (a password) is read with the secrets client, never from dc's configuration, and never reaches a log
 * or a message.
 */
public interface HostStateStoreInitializer extends ProviderInitializer<HostStateStore> {
}
