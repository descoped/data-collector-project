package io.descoped.dc.core.observer;

import io.descoped.dc.api.observer.EngineObserver;
import io.descoped.dc.testkit.contract.EngineObserverContract;

import java.util.UUID;

/*
 * The engine's observers as one, the found ones with an added one that fails on every event, hold to the contract of
 * an engine observer: what an observer throws stays with it.
 */
class EngineObserversContractTest extends EngineObserverContract {

    @Override
    protected EngineObserver observer(UUID workerId) {
        EngineObservers observers = new EngineObservers(EngineObservers.load());
        observers.add(new EngineObserversTest.FailingObserver());
        return observers;
    }
}
