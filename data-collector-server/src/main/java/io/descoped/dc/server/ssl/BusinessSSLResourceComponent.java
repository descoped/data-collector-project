package io.descoped.dc.server.ssl;

import io.descoped.config.DynamicConfiguration;
import io.descoped.dc.application.spi.Component;
import io.descoped.dc.core.certificate.SecretManagerSSLResource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The business certificate resource as a component of the application: the certificate bundle of the secrets provider
 * in {@value SecretManagerSSLResource#PROVIDER_KEY} (any provider of secrets-client the image ships), which the workers
 * are given ({@code Worker.useBusinessSSLResourceSupplier}), or none when the setting is not there.
 */
public class BusinessSSLResourceComponent implements Component {

    private static final Logger LOG = LoggerFactory.getLogger(BusinessSSLResourceComponent.class);

    private final BusinessSSLResourceSupplier businessSSLResourceSupplier;

    /**
     * Creates the component.
     *
     * @param configuration the configuration of the server
     */
    public BusinessSSLResourceComponent(DynamicConfiguration configuration) {
        String provider = configuration.find(SecretManagerSSLResource.PROVIDER_KEY).orElse(null);
        this.businessSSLResourceSupplier = provider == null ? null
                : new BusinessSSLResourceSupplier(() -> new SecretManagerSSLResource(configuration.asMap()));
        if (provider != null) {
            LOG.info("Use delegated certificate provider: {}", provider);
        }
    }

    @Override
    public void initialize() {
        // the supplier is made at construction
    }

    @Override
    public boolean isOpen() {
        return false;
    }

    @Override
    @SuppressWarnings("unchecked") // the caller names the delegate's type
    public <R> R getDelegate() {
        return (R) businessSSLResourceSupplier;
    }

    @Override
    public void close() {
        // the supplier's resources are closed by its user
    }
}
