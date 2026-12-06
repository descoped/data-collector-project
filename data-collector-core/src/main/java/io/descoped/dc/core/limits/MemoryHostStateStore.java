package io.descoped.dc.core.limits;

import io.descoped.dc.api.limits.HostStateForm;
import io.descoped.dc.api.limits.HostStateStore;
import io.descoped.dc.api.limits.StoredHost;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * The store of host state in memory: the store of a worker built alone (tests, samples) and of the JVM's host limiters
 * until the server gives them its own. It keeps each state in {@link HostStateForm}, as every store does, so it reads
 * and drops what it keeps as the others do; what it keeps lives as long as the registry that has it.
 */
public final class MemoryHostStateStore implements HostStateStore {

    private final int hostsKept;
    private final Map<String, byte[]> forms = new HashMap<>();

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
        if (hostsKept < 1) {
            throw new IllegalArgumentException("A store keeps at least 1 host, not " + hostsKept);
        }
        this.hostsKept = hostsKept;
    }

    @Override
    public String name() {
        return "memory";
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
        while (forms.size() > hostsKept) {
            forms.remove(oldest(host));
        }
    }

    // the host written longest ago, one whose form this dc does not read first; never the one just kept
    private String oldest(String kept) {
        String oldest = null;
        Instant at = null;
        for (Map.Entry<String, byte[]> entry : forms.entrySet()) {
            if (entry.getKey().equals(kept)) {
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
        return forms.remove(host) != null;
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
        stale.forEach(forms::remove);
        return stale.size();
    }

    @Override
    public void close() {
        // what it keeps lives as long as the registry that has it
    }
}
