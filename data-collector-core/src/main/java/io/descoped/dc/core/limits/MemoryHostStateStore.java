package io.descoped.dc.core.limits;

import io.descoped.dc.api.limits.Budget;
import io.descoped.dc.api.limits.HostStateForm;
import io.descoped.dc.api.limits.HostStateStore;
import io.descoped.dc.api.limits.Lease;
import io.descoped.dc.api.limits.StoredHost;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.UnaryOperator;

/**
 * The store of host state in memory: the store of a worker built alone (in a test or an application that embeds dc)
 * and of the JVM's host limiters until the server gives them its own. It keeps each state in {@link HostStateForm}, as
 * every store does, so it reads and drops what it keeps as the others do; what it keeps lives as long as the registry
 * that has it. It keeps the leases of each budget beside its state, and an update is one step under the store's lock.
 * <p>
 * A store made {@link #shared() shared} stands for a store several instances use: the registries of host limiters in
 * one JVM that are given it share the budget of each host as instances on one shared store do (tests).
 */
public final class MemoryHostStateStore implements HostStateStore {

    private final int hostsKept;
    private final boolean shared;
    private final Map<String, byte[]> forms = new HashMap<>();
    private final Map<String, List<Lease>> leases = new HashMap<>();

    /**
     * A store of at most {@link HostStateStore#HOSTS_KEPT} hosts.
     */
    public MemoryHostStateStore() {
        this(HOSTS_KEPT);
    }

    /**
     * A store of at most so many hosts.
     *
     * @param hostsKept the most hosts it keeps, at least 1
     * @throws IllegalArgumentException when it is under 1
     */
    public MemoryHostStateStore(int hostsKept) {
        this(hostsKept, false);
    }

    /**
     * A store of at most so many hosts, which several registries of host limiters may share.
     *
     * @param hostsKept the most hosts it keeps, at least 1
     * @param shared    whether it stands for a store several instances use
     * @throws IllegalArgumentException when the hosts kept are under 1
     */
    public MemoryHostStateStore(int hostsKept, boolean shared) {
        if (hostsKept < 1) {
            throw new IllegalArgumentException("A store keeps at least 1 host, not " + hostsKept);
        }
        this.hostsKept = hostsKept;
        this.shared = shared;
    }

    @Override
    public String name() {
        return "memory";
    }

    @Override
    public boolean shared() {
        return shared;
    }

    @Override
    public synchronized Optional<StoredHost> load(String host) {
        byte[] form = forms.get(host);
        return form == null ? Optional.empty() : HostStateForm.read(host, form);
    }

    @Override
    public synchronized void save(String host, StoredHost state) {
        putForm(host, HostStateForm.write(state));
    }

    /**
     * Keeps a form as it is given, as a later dc might have written it; the bound holds.
     *
     * @param host the host
     * @param form the form
     */
    synchronized void putForm(String host, byte[] form) {
        forms.put(host, form.clone());
        Instant now = Instant.now();
        while (forms.size() > hostsKept) {
            String dropped = oldest(host, now);
            if (dropped == null) {
                // every other host holds a live lease: the bound waits for one to end
                return;
            }
            forms.remove(dropped);
            leases.remove(dropped);
        }
    }

    // the host written longest ago, one whose form this dc does not read first; never the one just kept, nor one with
    // a live lease (instances share its budget now); or null when there is none
    private String oldest(String kept, Instant now) {
        String oldest = null;
        Instant at = null;
        for (Map.Entry<String, byte[]> entry : forms.entrySet()) {
            if (entry.getKey().equals(kept)
                    || leases.getOrDefault(entry.getKey(), List.of()).stream().anyMatch(one -> one.liveAt(now))) {
                continue;
            }
            Instant written = HostStateForm.written(entry.getValue()).orElse(Instant.MIN);
            if (oldest == null || written.isBefore(at) || (written.equals(at) && entry.getKey().compareTo(oldest) < 0)) {
                oldest = entry.getKey();
                at = written;
            }
        }
        return oldest;
    }

    @Override
    public synchronized boolean delete(String host) {
        boolean leased = leases.remove(host) != null;
        return forms.remove(host) != null || leased;
    }

    @Override
    public synchronized List<String> hosts() {
        List<String> hosts = new ArrayList<>(forms.keySet());
        hosts.sort(null);
        return hosts;
    }

    @Override
    public synchronized int count() {
        return forms.size();
    }

    @Override
    public synchronized int deleteStale(Instant writtenBefore, Instant now) {
        List<String> stale = new ArrayList<>();
        forms.forEach((host, form) -> {
            if (HostStateForm.stale(form, writtenBefore, now)) {
                stale.add(host);
            }
        });
        stale.forEach(host -> {
            forms.remove(host);
            leases.remove(host);
        });
        return stale.size();
    }

    @Override
    public synchronized Budget update(String key, UnaryOperator<Budget> change) {
        Budget changed = change.apply(budget(key));
        if (changed.state() != null) {
            putForm(key, HostStateForm.write(changed.state()));
        }
        if (changed.leases().isEmpty()) {
            leases.remove(key);
        } else {
            leases.put(key, changed.leases());
        }
        return budget(key);
    }

    @Override
    public synchronized Budget read(String key) {
        return budget(key);
    }

    private Budget budget(String key) {
        return new Budget(load(key).orElse(null), leases.getOrDefault(key, List.of()));
    }

    @Override
    public void close() {
        // what it keeps lives as long as the registry that has it
    }
}
