package io.descoped.dc.integration.connector;

import io.descoped.dc.core.executor.WorkerSeams;
import io.descoped.dc.test.server.TestUriResolver;
import io.descoped.dc.test.simulator.Simulator;
import io.descoped.dc.testkit.SpecificationCase;
import io.descoped.dc.testkit.engine.CaseEngine;
import io.descoped.dc.testkit.simulator.ScriptedSource;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * A case of the test kit for the runs of a connector, which holds what core's {@code EngineCase} holds of every run:
 * its workers share the JVM's host limiters, cleared when the case starts, and when it closes every run gave back each
 * place it took at a host and left its hosts.
 */
final class ConnectorCase extends SpecificationCase {

    private ConnectorCase(TestUriResolver testServer) {
        // the scripted source of the test server, as core's EngineCase serves it
        super(Simulator.scripted(), Simulator.baseURL(testServer, ScriptedSource.NAME));
        WorkerSeams.clearSharedHosts();
        CaseEngine.customize(this, (builder, store) -> builder.shareHostLimits());
    }

    /**
     * Starts a case: the scripted source is reset, a store is opened, and the JVM's host limiters are cleared.
     *
     * @param testServer the test server
     * @return the case
     */
    public static ConnectorCase of(TestUriResolver testServer) {
        return new ConnectorCase(testServer);
    }

    /**
     * Closes the case as the kit does, then asserts that every run gave back every place it took at a host and left
     * its hosts.
     */
    @Override
    public void close() {
        try {
            super.close();
        } finally {
            CaseEngine.forget(this);
        }
        assertEquals(List.of(), WorkerSeams.hostsLeft(), "every run gave back its places and left its hosts");
    }
}
