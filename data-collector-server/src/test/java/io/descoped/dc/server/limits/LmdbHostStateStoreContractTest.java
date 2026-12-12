package io.descoped.dc.server.limits;

import io.descoped.config.DynamicConfiguration;
import io.descoped.dc.api.limits.HostStateStore;
import io.descoped.dc.api.limits.HostStateStoreProvider;
import io.descoped.dc.api.limits.StoredHost;
import io.descoped.dc.core.health.HostLimits;
import io.descoped.dc.server.db.LmdbEnvironment;
import io.descoped.dc.testkit.contract.HostStateStoreContract;
import io.descoped.dc.test.server.TestServer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermission;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.ServiceConfigurationError;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/*
 * The server's store of host state, in LMDB, keeps the contract of every store, and what it keeps outlives it. It is
 * in a directory no topic can have; one directory is opened once in a process; a store that cannot be opened fails the
 * server's start; a bad number of hosts kept or forget time is refused.
 */
class LmdbHostStateStoreContractTest extends HostStateStoreContract {

    private Path location;

    @BeforeEach
    void freshLocation() {
        location = Path.of("target", "host-state-store-test", Long.toString(System.nanoTime())).toAbsolutePath();
        LmdbEnvironment.removePath(location);
    }

    private DynamicConfiguration configuration(Map<String, String> more) {
        return DynamicConfiguration.builder()
                .value("data.collector.lmdb.directory", location.toString())
                .values(more)
                .build();
    }

    @Override
    protected HostStateStore store(int hostsKept) {
        return LmdbHostStateStore.open(configuration(Map.of(LmdbHostStateStore.HOSTS_KEPT_KEY,
                Integer.toString(hostsKept))));
    }

    @Override
    protected void writeForm(HostStateStore store, String host, byte[] form) {
        ((LmdbHostStateStore) store).putForm(host, form);
    }

    @Override
    protected boolean keepsAfterClose() {
        return true;
    }

    @Test
    void thatTheStoreIsInADirectoryOfItsOwnOpenedOnceInAProcess() {
        try (LmdbHostStateStore first = LmdbHostStateStore.open(configuration(Map.of()))) {
            LmdbHostStateStore second = LmdbHostStateStore.open(configuration(Map.of()));
            assertSame(first, second, "one directory, one environment");
            assertEquals(location.resolve("_host-limits"), first.directory());
            assertEquals("local", first.name());
            second.close();
            first.save("a.test", new StoredHost(1, null, null, null, null, 0, null, Instant.EPOCH, List.of(), null));
            assertEquals(1, first.hosts().size(), "open until the last user closes it");
        }
        assertThrows(IllegalArgumentException.class, () -> LmdbEnvironment.named(null, location, "a-topic", "db"),
                "a name a topic can have is refused");
    }

    @Test
    void thatABadSettingIsRefusedNamingItsKey() {
        DynamicConfiguration zero = configuration(Map.of(LmdbHostStateStore.HOSTS_KEPT_KEY, "0"));
        IllegalArgumentException kept = assertThrows(IllegalArgumentException.class,
                () -> LmdbHostStateStore.open(zero));
        assertEquals("data.collector.limits.hosts-kept is not a whole number of 1 or more", kept.getMessage());
        Map<String, String> refusals = new LinkedHashMap<>();
        refusals.put("a week", "data.collector.limits.forget is not an ISO-8601 duration, such as PT30S");
        refusals.put("PT0S", "data.collector.limits.forget is not above zero");
        refusals.put("-P1D", "data.collector.limits.forget is below zero");
        refusals.forEach((value, message) -> {
            HostStateComponent component = new HostStateComponent(configuration(Map.of(HostLimits.FORGET, value)));
            IllegalArgumentException forget = assertThrows(IllegalArgumentException.class, component::initialize,
                    "the server does not start");
            assertEquals(message, forget.getMessage(), value);
            assertFalse(component.isOpen(), "no store is opened");
        });
        DynamicConfiguration words = configuration(Map.of(HostStateComponent.LEASE, "ten seconds"));
        IllegalArgumentException lease = assertThrows(IllegalArgumentException.class,
                () -> HostStateComponent.lease(words));
        assertEquals("data.collector.limits.lease is not an ISO-8601 duration, such as PT30S", lease.getMessage());
        assertEquals(Duration.ofSeconds(10), HostStateComponent.lease(configuration(Map.of())));
    }

    // the store is local unless the configuration names another; a name no provider has fails the start, naming the key
    @Test
    void thatTheStoreIsLocalUnlessAProviderIsNamed() {
        try (HostStateStore local = HostStateComponent.open(configuration(Map.of(HostStateComponent.STORE, "local")))) {
            assertEquals("local", local.name());
            assertFalse(local.shared(), "one instance's store: no leases are divided");
        }
        DynamicConfiguration nowhere = configuration(Map.of(HostStateComponent.STORE, "nowhere"));
        IllegalArgumentException unknown = assertThrows(IllegalArgumentException.class,
                () -> HostStateComponent.open(nowhere));
        assertTrue(unknown.getMessage().startsWith("data.collector.limits.store names no store of host state"),
                unknown.getMessage());
        assertFalse(unknown.getMessage().contains("nowhere"), "a configuration value is not repeated");
        assertEquals("data.collector.limits.store names no store of host state this server has; it has local and"
                + " postgres", unknown.getMessage(),
                "the server's module path has the provider postgres: the stores it has are named");
    }

    // two providers give the name: the start fails and says so, without repeating the configured value
    @Test
    void thatANameTwoProvidersGiveFailsTheStartSayingSo() {
        DynamicConfiguration shared = configuration(Map.of(HostStateComponent.STORE, "shared-store"));
        IllegalArgumentException twice = assertThrows(IllegalArgumentException.class,
                () -> HostStateComponent.open(shared,
                        () -> Set.of("shared-store"), (name, _) -> {
                            throw new ServiceConfigurationError("More than one provider of "
                                    + HostStateStoreProvider.class.getName() + " is named '" + name + "': [a, b]");
                        }));
        assertEquals("data.collector.limits.store names a store of host state that more than one provider on the"
                + " module path has", twice.getMessage());
    }

    // fail closed: an installed provider that cannot be made stops the choice of any store, named by its class
    @Test
    void thatAProviderThatCannotBeLoadedFailsTheStartNamingItsClass() {
        String loading = "The provider com.example.BrokenStoreProvider of " + HostStateStoreProvider.class.getName()
                + " cannot be loaded: it failed with java.lang.IllegalStateException";
        DynamicConfiguration shared = configuration(Map.of(HostStateComponent.STORE, "shared-store"));
        IllegalStateException broken = assertThrows(IllegalStateException.class,
                () -> HostStateComponent.open(shared,
                        () -> {
                            throw new ServiceConfigurationError(loading);
                        }, (_, _) -> {
                            throw new AssertionError("no store is opened");
                        }));
        assertEquals("data.collector.limits.store cannot be chosen: " + loading, broken.getMessage());
        assertFalse(broken.getMessage().contains("shared-store"), "a configuration value is not repeated");
    }

    // fail closed: the directory of the indexes is a file, so the store cannot be opened, and the server does not start
    @Test
    void thatAStoreThatCannotBeOpenedFailsTheServersStart() throws IOException {
        Files.createDirectories(location.getParent());
        Path file = Files.writeString(location, "not a directory");
        DynamicConfiguration configuration = DynamicConfiguration.builder()
                .value("data.collector.content.store", "rawdata")
                .value("rawdata.client.provider", "memory")
                .value("data.collector.server.host", "127.0.0.1")
                .value("data.collector.lmdb.directory", file.toString())
                .build();
        assertThrows(RuntimeException.class, () -> TestServer.create(configuration));
    }

    // a database that LMDB cannot read, as a damaged disk leaves it: the start fails with a message that names the
    // store, its directory and the key of where it is, never the path, and says how to start without it
    @Test
    void thatADamagedStoreFailsTheStartSayingWhatToDo() throws IOException {
        try (LmdbHostStateStore store = LmdbHostStateStore.open(configuration(Map.of()))) {
            store.save("a.test", new StoredHost(1, null, null, null, null, 0, null, Instant.EPOCH, List.of(), null));
        }
        Path data = location.resolve("_host-limits").resolve("data.mdb");
        byte[] damaged = Files.readAllBytes(data);
        for (int i = 0; i < 8192 && i < damaged.length; i++) {
            damaged[i] = (byte) (i * 31 + 7);
        }
        Files.write(data, damaged);
        DynamicConfiguration configured = configuration(Map.of());
        IllegalStateException refused = assertThrows(IllegalStateException.class,
                () -> LmdbHostStateStore.open(configured));
        assertEquals("The store of host state local cannot be opened: _host-limits under"
                + " data.collector.lmdb.directory is not a database it can read"
                + " (Env.FileInvalidException). Remove that directory to start without what the host limiter"
                + " learned and without the blocks in force", refused.getMessage());
        assertFalse(refused.getMessage().contains(location.toString()), "no configured value");
    }

    // only what LMDB says is a damaged database is told to remove the store: a store dc may not read or write (a
    // volume of another owner, as a full disk or a read-only file system are) is whole, and so are its blocks in force
    @Test
    void thatAStoreItMayNotOpenIsNotCalledDamaged() throws IOException {
        try (LmdbHostStateStore store = LmdbHostStateStore.open(configuration(Map.of()))) {
            store.save("a.test", new StoredHost(1, null, null, null, null, 0, null, Instant.EPOCH, List.of(), null));
        }
        Path data = location.resolve("_host-limits").resolve("data.mdb");
        Set<PosixFilePermission> before = Files.getPosixFilePermissions(data);
        Files.setPosixFilePermissions(data, Set.of());
        DynamicConfiguration configured = configuration(Map.of());
        try {
            RuntimeException refused = assertThrows(RuntimeException.class,
                    () -> LmdbHostStateStore.open(configured));
            assertFalse(String.valueOf(refused.getMessage()).contains("Remove that directory"),
                    "a store it may not open is not called damaged: " + refused);
        } finally {
            Files.setPosixFilePermissions(data, before);
        }
        try (LmdbHostStateStore store = LmdbHostStateStore.open(configuration(Map.of()))) {
            assertTrue(store.load("a.test").isPresent(), "the store is whole once it may be opened again");
        }
    }
}
