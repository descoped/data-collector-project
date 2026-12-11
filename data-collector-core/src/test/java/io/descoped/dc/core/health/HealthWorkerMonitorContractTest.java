package io.descoped.dc.core.health;

import io.descoped.dc.api.observer.EngineObserver;
import io.descoped.dc.testkit.contract.EngineObserverContract;

import java.util.UUID;

/*
 * The health monitor of a worker holds to the contract of an engine observer: it hears every worker's events and keeps
 * its own worker's.
 */
class HealthWorkerMonitorContractTest extends EngineObserverContract {

    @Override
    protected EngineObserver observer(UUID workerId) {
        return new HealthWorkerMonitor(workerId, null);
    }
}
