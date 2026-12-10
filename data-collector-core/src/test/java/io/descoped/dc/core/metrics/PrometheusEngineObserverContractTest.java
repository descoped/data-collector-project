package io.descoped.dc.core.metrics;

import io.descoped.dc.api.observer.EngineObserver;
import io.descoped.dc.testkit.contract.EngineObserverContract;

import java.util.UUID;

/*
 * The engine's Prometheus metrics hold to the contract of an engine observer. They count into the JVM's registry,
 * under the contract's own specification and topic.
 */
class PrometheusEngineObserverContractTest extends EngineObserverContract {

    @Override
    protected EngineObserver observer(UUID workerId) {
        return new PrometheusEngineObserver();
    }
}
