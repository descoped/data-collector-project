package io.descoped.dc.server;

import io.descoped.config.DynamicConfiguration;
import io.descoped.dc.application.server.Configurations;
import io.descoped.dc.application.server.UndertowApplication;
import io.descoped.dc.core.util.JavaUtilLoggerBridge;
import io.descoped.dc.server.plugins.Plugins;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;


/**
 * The data collector server: reads the configuration, installs the plug-ins ({@link Plugins}) and runs the application
 * until it is stopped.
 */
public class Server {

    /**
     * Creates the class; the server is started by {@link #main(String[])}.
     */
    public Server() {
        // the server is started by main
    }

    private static final Logger LOG = LoggerFactory.getLogger(Server.class);


    // the sources of the configuration, which the check of specification files reads too
    static DynamicConfiguration configuration() {
        return DynamicConfiguration.builder()
                .source(Configurations.propertiesResource("application-defaults.properties"))
                .source(Configurations.propertiesResource("/conf/application-defaults.properties"))
                .source(Configurations.propertiesResource("/conf/application.properties"))
                .source(Configurations.propertiesResource("/conf/application-override.properties"))
                .source(Configurations.environment("DC_"))
                .source(Configurations.systemProperties())
                .build();
    }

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

        DynamicConfiguration configuration = configuration();
        // before anything looks a provider up: a plug-in that cannot be installed stops the start
        Plugins.load(configuration).install();
        UndertowApplication application = UndertowApplication.initializeUndertowApplication(configuration);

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
