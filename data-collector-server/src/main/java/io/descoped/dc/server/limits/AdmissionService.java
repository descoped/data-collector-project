package io.descoped.dc.server.limits;

import io.descoped.config.DynamicConfiguration;
import io.descoped.dc.core.admission.ClientAdmissions;
import io.descoped.dc.server.base.spi.Service;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * The admissions of the clients outside dc's process, to the hosts the operator declared ({@link DeclaredHosts}). A
 * declaration that is not of its form stops the server's start. Stopped with the services, so before the store of host
 * state is released: every place a client holds is given back.
 */
public class AdmissionService implements Service {

    private final ClientAdmissions admissions;
    // a wait for a place blocks its thread: each is on a virtual thread, never on one of the server's own
    private final ExecutorService waits = Executors.newVirtualThreadPerTaskExecutor();

    /**
     * Creates the service.
     *
     * @param configuration the server's configuration
     * @throws IllegalArgumentException when a declaration is not of its form; the message names its key
     */
    public AdmissionService(DynamicConfiguration configuration) {
        this.admissions = ClientAdmissions.of(DeclaredHosts.of(configuration.asMap()), configuration.asMap());
    }

    ClientAdmissions admissions() {
        return admissions;
    }

    ExecutorService waits() {
        return waits;
    }

    @Override
    public boolean isEnabled() {
        return true;
    }

    @Override
    public void start() {
        // the admissions are open from the first request
    }

    @Override
    public void stop() {
        waits.shutdownNow();
        admissions.close();
    }
}
