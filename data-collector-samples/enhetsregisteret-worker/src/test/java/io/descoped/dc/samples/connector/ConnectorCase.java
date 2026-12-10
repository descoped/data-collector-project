package io.descoped.dc.samples.connector;

import io.descoped.dc.api.content.ContentStore;
import io.descoped.dc.core.executor.Worker;
import io.descoped.dc.core.executor.WorkerSeams;
import io.descoped.dc.test.server.TestUriResolver;
import io.descoped.dc.test.simulator.Simulator;
import io.descoped.dc.testkit.SpecificationCase;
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

    @Override
    protected void customize(Worker.WorkerBuilder builder, ContentStore store) {
        builder.shareHostLimits();
        super.customize(builder, store);
    }

    /**
     * Closes the case as the kit does, then asserts that every run gave back every place it took at a host and left
     * its hosts.
     */
    @Override
    public void close() {
        super.close();
        assertEquals(List.of(), WorkerSeams.hostsLeft(), "every run gave back its places and left its hosts");
    }
}
