package io.descoped.dc.server.base;

import io.descoped.config.DynamicConfiguration;
import io.descoped.dc.api.configuration.ConfigurationDuration;
import io.descoped.dc.server.base.controller.CORSHandler;
import io.descoped.dc.server.base.controller.CorsPolicy;
import io.descoped.dc.server.base.controller.DispatchController;
import io.descoped.dc.server.base.health.HealthApplicationMonitor;
import io.descoped.dc.server.base.health.HealthApplicationResource;
import io.descoped.dc.server.base.health.HealthConfigResource;
import io.descoped.dc.server.base.health.HealthContextsResource;
import io.descoped.dc.server.base.health.HealthResourceFactory;
import io.descoped.dc.server.base.metrics.MetricsApplicationResource;
import io.descoped.dc.server.base.security.AuthenticationHandler;
import io.descoped.dc.server.base.spi.Authenticator;
import io.descoped.dc.server.base.spi.Component;
import io.descoped.dc.server.base.spi.Controller;
import io.descoped.dc.server.base.spi.Service;
import io.prometheus.metrics.instrumentation.jvm.JvmMetrics;
import io.undertow.Handlers;
import io.undertow.Undertow;
import io.undertow.server.HttpHandler;
import io.undertow.server.handlers.PathHandler;
import io.undertow.util.StatusCodes;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.net.InetSocketAddress;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.NavigableMap;
import java.util.ServiceLoader;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * The data collector application on Undertow: its controllers, components and services.
 */
public class UndertowApplication {

    private static final Logger LOG = LoggerFactory.getLogger(UndertowApplication.class);
    // how long a browser may keep the answer to a preflight, an ISO-8601 duration
    private static final String CORS_MAX_AGE = "data.collector.server.cors.allow.max-age";

    private final Undertow server;
    private final String host;
    private volatile int port;
    private final Map<Class<? extends Component>, Component> components;
    private final Map<Class<? extends Service>, Service> services;
    private final HealthApplicationMonitor applicationMonitor;

    private UndertowApplication(DynamicConfiguration configuration,
                                String host,
                                int port,
                                DispatchController dispatchController,
                                Map<Class<? extends Component>, Component> components,
                                Map<Class<? extends Service>, Service> services,
                                HealthApplicationMonitor applicationMonitor) {
        this.host = host;
        this.port = port;
        this.components = components;
        this.services = services;
        this.applicationMonitor = applicationMonitor;

        PathHandler pathHandler = Handlers.path();

        pathHandler.addPrefixPath("/", dispatchController);

        // every request is authenticated; CORS, when it is configured, answers preflights before that
        HttpHandler handler = new AuthenticationHandler(authenticator(configuration), pathHandler);
        if (!configuration.get("data.collector.server.cors.allow.origin", "").isBlank()) {
            handler = configureCORSHandler(configuration, handler);
        }

        this.server = Undertow.builder()
                .addHttpListener(port, host)
                .setHandler(handler)
                .build();
        this.applicationMonitor.setServerStatus(HealthApplicationMonitor.ServerStatus.INITIALIZED);
    }

    // the provider named by data.collector.server.authentication.provider (default bearer), initialized; the server does not start
    // without one
    static Authenticator authenticator(DynamicConfiguration configuration) {
        String name = configuration.get("data.collector.server.authentication.provider", "bearer");
        Authenticator authenticator = select(ServiceLoader.load(Authenticator.class, UndertowApplication.class.getClassLoader())
                .stream()
                .map(ServiceLoader.Provider::get)
                .toList(), name);
        authenticator.initialize(configuration);
        LOG.info("Authentication provider: {}", name);
        return authenticator;
    }

    // exactly one provider has the name: a second jar must not replace the authenticator unnoticed
    static Authenticator select(List<Authenticator> providers, String name) {
        List<Authenticator> named = providers.stream().filter(provider -> name.equals(provider.name())).toList();
        if (named.isEmpty()) {
            throw new IllegalStateException("No authentication provider named: " + name);
        }
        if (named.size() > 1) {
            throw new IllegalStateException("More than one authentication provider named: " + name);
        }
        return named.get(0);
    }

    private CORSHandler configureCORSHandler(DynamicConfiguration configuration, HttpHandler next) {
        List<Pattern> corsAllowOrigin = Stream.of(configuration.get("data.collector.server.cors.allow.origin", "")
                .split(",")).map(Pattern::compile).toList();
        Set<String> corsAllowMethods = Set.of(configuration.get("data.collector.server.cors.allow.methods", "POST,GET,PUT,DELETE,HEAD")
                .split(","));
        Set<String> corsAllowHeaders = Set.of(configuration.get("data.collector.server.cors.allow.headers", "Content-Type,Authorization")
                .split(","));
        boolean corsAllowCredentials = Boolean.parseBoolean(configuration.find("data.collector.server.cors.allow.credentials").orElse(null));
        Duration maxAge = ConfigurationDuration.read(CORS_MAX_AGE, configuration.find(CORS_MAX_AGE).orElse(null),
                Duration.ofMinutes(15));
        int corsMaxAge = (int) Math.min(Integer.MAX_VALUE, maxAge.toSeconds());

        return new CORSHandler(next, new CorsPolicy(corsAllowOrigin, corsAllowCredentials, StatusCodes.NO_CONTENT,
                corsMaxAge, corsAllowMethods, corsAllowHeaders));
    }

    /**
     * Initializes the application on the port in {@code data.collector.server.port}.
     *
     * @param configuration the configuration
     * @return the application, not started
     */
    public static UndertowApplication initializeUndertowApplication(DynamicConfiguration configuration) {
        int port = Integer.parseInt(configuration.find("data.collector.server.port").orElse(null));
        return initializeUndertowApplication(configuration, port);
    }

    /**
     * Initializes the application on a port.
     *
     * @param configuration the configuration
     * @param port          the port
     * @return the application, not started
     */
    public static UndertowApplication initializeUndertowApplication(DynamicConfiguration configuration,
                                                                    Integer port) {
        if (!Boolean.parseBoolean(configuration.find("data.collector.metrics.jvm.disabled").orElse(null))) {
            // the JVM and process metrics; registered once per registry, so a second application adds nothing
            JvmMetrics.builder().register();
        }
        LOG.info("Initializing Data Collector server ...");

        MetricsApplicationResource.started();

        HealthResourceFactory healthResourceFactory = HealthResourceFactory.create();
        healthResourceFactory.getHealthResource(HealthConfigResource.class).setConfiguration(configuration.asMap());
        HealthApplicationMonitor applicationMonitor = healthResourceFactory.getHealthResource(HealthApplicationResource.class).getMonitor();
        applicationMonitor.setServerStatus(HealthApplicationMonitor.ServerStatus.INITIALIZING);

        String host = configuration.get("data.collector.server.host", "localhost");

        applicationMonitor.setHost(host);
        applicationMonitor.setPort(port);

        // scan and register Components
        InjectionParameters componentInjectionParameters = new InjectionParameters();
        componentInjectionParameters.register(DynamicConfiguration.class, configuration);
        Map<Class<? extends Component>, Component> components = new LinkedHashMap<>();
        for (Class<Component> componentClass : ServiceProviderDiscovery.discover(Component.class)) {
            Component component = componentInjectionParameters.newInstance(componentClass);
            component.initialize();
            componentInjectionParameters.register(componentClass, component);
            components.put(componentClass, component);
            LOG.info("Registered component: {}", componentClass.getName());
        }

        // scan and register Services and copy all components to service injection params
        InjectionParameters serviceInjectionParameters = new InjectionParameters();
        serviceInjectionParameters.putAll(componentInjectionParameters);
        serviceInjectionParameters.register(HealthResourceFactory.class, healthResourceFactory);

        InjectionParameters controllerInjectionParameters = new InjectionParameters();
        controllerInjectionParameters.putAll(serviceInjectionParameters);

        Map<Class<? extends Service>, Service> services = new LinkedHashMap<>();
        for (Class<Service> serviceClass : ServiceProviderDiscovery.discover(Service.class)) {
            Service service = serviceInjectionParameters.newInstance(serviceClass);
            if (service.isEnabled()) {
                controllerInjectionParameters.register(serviceClass, service);
                services.put(serviceClass, service);
                LOG.info("Registered service: {}", serviceClass.getName());
            }
        }

        // scan and register Controllers and copy all services to controller injection params
        HealthContextsResource healthContextsResource = healthResourceFactory.getHealthResource(HealthContextsResource.class);
        NavigableMap<String, Controller> controllers = new TreeMap<>();
        for (Class<Controller> controllerClass : ServiceProviderDiscovery.discover(Controller.class)) {
            Controller controller = controllerInjectionParameters.newInstance(controllerClass);
            String contextPath = controller.contextPath();
            controllers.put(contextPath, controller);
            healthContextsResource.add(contextPath, controller.allowedMethods(), controllerClass);
            LOG.info("Registered controller: {} ->  {}", contextPath, controller.getClass().getName());
        }

        DispatchController dispatchController = new DispatchController(controllers);

        return new UndertowApplication(configuration, host, port, dispatchController, components, services, applicationMonitor);
    }

    /**
     * The host the server listens on.
     *
     * @return the host
     */
    public String getHost() {
        return host;
    }

    /**
     * The port the server listens on. Once the server is started, the port it is bound to, so an application
     * initialized on port {@code 0} reports the ephemeral port it got.
     *
     * @return the port
     */
    public int getPort() {
        return port;
    }

    /**
     * Starts the server.
     */
    public void start() {
        server.start();
        // the port the listener got, which differs from the one asked for when that is 0
        if (server.getListenerInfo().getFirst().getAddress() instanceof InetSocketAddress address) {
            port = address.getPort();
            applicationMonitor.setPort(port);
        }
        enableAllServices();
        applicationMonitor.setServerStatus(HealthApplicationMonitor.ServerStatus.RUNNING);
        LOG.info("Started Data Collector. PID {}", ProcessHandle.current().pid());
        LOG.info("Listening on {}:{}", host, port);
    }

    /**
     * Stops the server, its services and components.
     */
    public void stop() {
        applicationMonitor.setServerStatus(HealthApplicationMonitor.ServerStatus.SHUTTING_DOWN);
        server.stop();
        for (Service service : services.values()) {
            service.stop();
        }
        for (Component component : components.values()) {
            try {
                component.close();
            } catch (Exception e) {
                throw new RuntimeException(e);
            }
        }
        applicationMonitor.setServerStatus(HealthApplicationMonitor.ServerStatus.SHUTDOWN);
        LOG.info("Leaving.. Bye!");
    }

    /**
     * Starts every service.
     */
    public void enableAllServices() {
        for (Service service : services.values()) {
            LOG.info("Starting: {}", service.getClass().getName());
            service.start();
        }
    }

    /**
     * Starts a service.
     *
     * @param service the service's class
     */
    public void enable(Class<? extends Service> service) {
        services.get(service).start();
    }

    /**
     * Stops a service.
     *
     * @param service the service's class
     */
    public void disable(Class<? extends Service> service) {
        services.get(service).stop();
    }

    /**
     * The server, a component or a service of a class.
     *
     * @param clazz the class
     * @param <R>   the type
     * @return the object
     * @throws UnsupportedOperationException if the application has none of the class
     */
    public <R> R unwrap(Class<R> clazz) {
        if (clazz.isAssignableFrom(server.getClass())) {
            return clazz.cast(server);
        } else {
            if (components.containsKey(clazz)) {
                return clazz.cast(components.get(clazz));
            }
            if (services.containsKey(clazz)) {
                return clazz.cast(services.get(clazz));
            }
            throw new UnsupportedOperationException("Unable to unwrap class: " + clazz);
        }
    }

}
