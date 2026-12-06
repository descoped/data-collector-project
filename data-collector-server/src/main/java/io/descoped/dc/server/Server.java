package io.descoped.dc.server;

import io.descoped.config.DynamicConfiguration;
import io.descoped.dc.application.server.Configurations;
import io.descoped.dc.application.server.UndertowApplication;
import io.descoped.dc.application.ssl.BusinessSSLResourceSupplier;
import io.descoped.dc.application.ssl.SecretManagerSSLResource;
import io.descoped.dc.core.util.JavaUtilLoggerBridge;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.function.Supplier;

/**
 * The data collector server: reads the configuration and runs the application until it is stopped.
 */
public class Server {

    /**
     * Creates the class; the server is started by {@link #main(String[])}.
     */
    public Server() {
        // the server is started by main
    }

    private static final Logger LOG = LoggerFactory.getLogger(Server.class);


    /**
     * Starts the server.
     *
     * @param args not used
     */
    public static void main(String[] args) {
        long now = System.currentTimeMillis();

        String logbackConfigurationFile = System.getenv("LOGBACK_CONFIGURATION_FILE");
        if (logbackConfigurationFile != null) {
            System.setProperty("log4j.configurationFile", logbackConfigurationFile);
        }
        JavaUtilLoggerBridge.installJavaUtilLoggerBridgeHandler();
        if (logbackConfigurationFile != null) {
            LOG.debug("Using logback configuration: {}", logbackConfigurationFile);
        }

        DynamicConfiguration.Builder configurationBuilder = DynamicConfiguration.builder()
                .source(Configurations.propertiesResource("application-defaults.properties"))
                .source(Configurations.propertiesResource("/conf/application-defaults.properties"))
                .source(Configurations.propertiesResource("/conf/application.properties"))
                .source(Configurations.propertiesResource("/conf/application-override.properties"));
        configurationBuilder
                .source(Configurations.environment("DC_"))
                .source(Configurations.systemProperties());

        DynamicConfiguration configuration = configurationBuilder.build();

        /*
         * The certificate bundle from a secrets provider (data.collector.sslBundle.secrets.provider: any provider of
         * secrets-client the image ships) is read here, so the core does not depend on a secret store. The supplier is
         * wrapped by the BusinessSSLResourceSupplier and passes a BusinessSSLResource to
         * Worker.useBusinessSSLResourceSupplier() in the core module.
         */

        String businessSslResourceProvider = configuration.find(SecretManagerSSLResource.PROVIDER_KEY).orElse(null);
        Supplier<SecretManagerSSLResource> sslResourceSupplier = () -> new SecretManagerSSLResource(configuration);

        UndertowApplication application = UndertowApplication.initializeUndertowApplication(configuration,
                businessSslResourceProvider != null ? new BusinessSSLResourceSupplier(sslResourceSupplier) : null);

        boolean interrupted = false;
        try {
            Runtime.getRuntime().addShutdownHook(new Thread(() -> {
                LOG.warn("ShutdownHook triggered..");
                application.stop();
            }));

            application.start();

            long time = System.currentTimeMillis() - now;
            LOG.info("Server started in {}ms..", time);

            // wait for termination signal
            try {
                Thread.currentThread().join();
            } catch (InterruptedException _) {
                // the termination signal: the application is stopped first (finally), then the flag is restored
                interrupted = true;
            }
        } finally {
            application.stop();
            if (interrupted) {
                Thread.currentThread().interrupt();
            }
        }
    }
}
