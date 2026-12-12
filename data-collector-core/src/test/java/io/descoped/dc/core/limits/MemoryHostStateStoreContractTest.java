package io.descoped.dc.core.limits;

import io.descoped.dc.api.limits.HostStateStore;
import io.descoped.dc.testkit.contract.HostStateStoreContract;

/*
 * The store of host state in memory keeps the contract of every store; what it keeps lives as long as it does.
 */
class MemoryHostStateStoreContractTest extends HostStateStoreContract {

    @Override
    protected HostStateStore store(int hostsKept) {
        return new MemoryHostStateStore(hostsKept);
    }

    @Override
    protected void writeForm(HostStateStore store, String host, byte[] form) {
        ((MemoryHostStateStore) store).putForm(host, form);
    }

    @Override
    protected boolean keepsAfterClose() {
        return false;
    }
}
