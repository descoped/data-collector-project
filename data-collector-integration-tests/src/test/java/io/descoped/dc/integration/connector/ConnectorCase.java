package io.descoped.dc.integration.connector;

import io.descoped.dc.core.executor.WorkerSeams;
import io.descoped.dc.testkit.SpecificationCase;
import io.descoped.dc.testkit.engine.CaseEngine;
import io.descoped.dc.testkit.simulator.ScriptedSource;
import io.descoped.dc.testkit.simulator.SourceHost;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * A case of the test kit for the runs of a connector, which holds what core's {@code EngineCase} holds of every run:
 * its workers share the JVM's host limiters, cleared when the case starts, and when it closes every run gave back each
 * place it took at a host and left its hosts. It has a scripted source and a host of its own, which close with it.
 */
final class ConnectorCase extends SpecificationCase {

    private final SourceHost host;

    private ConnectorCase(SourceHost host, ScriptedSource source) {
        super(source, host.url(ScriptedSource.NAME));
        this.host = host;
        WorkerSeams.clearSharedHosts();
        CaseEngine.customize(this, (builder, store) -> builder.shareHostLimits());
    }

    /**
     * Starts a case: a scripted source of its own on a host of its own, a store, and the JVM's host limiters cleared.
     *
     * @return the case
     */
    public static ConnectorCase of() {
        SourceHost host = SourceHost.start();
        try {
            ScriptedSource source = new ScriptedSource();
            host.serve(ScriptedSource.NAME, source);
            return new ConnectorCase(host, source);
        } catch (RuntimeException | Error e) {
            host.close();
            throw e;
        }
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
            host.close();
            CaseEngine.forget(this);
        }
        assertEquals(List.of(), WorkerSeams.hostsLeft(), "every run gave back its places and left its hosts");
    }
}
