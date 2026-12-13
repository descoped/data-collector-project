---
title: "The server"
description: "The Undertow application, the parts of the server, its plug-in layers and the build of its image."
order: 8
section: Inside dc
---

# The server: the application, its parts and the image

This document covers the two modules that make Data Collector (dc) a server. `data-collector-server-base` is the
Undertow application: how it reads its configuration, finds its parts in `META-INF/services`, gives their constructors
their arguments, routes a request, authenticates it, answers CORS, and serves health and metrics.
`data-collector-server` is the server itself: the main class and the order it starts in, the components, services and
controllers that run [tasks](../glossary.md#task), check and dry-run specifications, list the language, show the host
limiter, keep the [store of host state](../glossary.md#store-of-host-state), load [plug-ins](../glossary.md#plug-in),
check and recover topics, and stop, and the image's two other commands, the check of specification files and the draft
from an API document. It ends with how to add a part, and how the image is built. It is for developers
who change or extend the server. The endpoints as an operator calls them are in [the REST API](../user/rest-api.md),
the image as an operator runs it in [operations](../user/operations.md), and every configuration key in
[configuration](../user/configuration.md).

## What the two modules are for

`data-collector-server-base` (JPMS module `io.descoped.dc.server.base`) knows nothing of specifications. It gives:

- the configuration sources of dc, `Configurations`;
- the application, `UndertowApplication`, which makes the parts it finds and holds them until it is stopped;
- the four kinds of part, in `io.descoped.dc.server.base.spi`: `Component`, `Service`, `Controller` and
  `Authenticator`, with `HttpMethod`;
- the handlers in front of every controller: CORS (`CORSHandler`), authentication (`AuthenticationHandler`) and the
  dispatch by path (`DispatchController`);
- the endpoints every server has: `/ping`, `/health` (`HealthController`) and `/metrics` (`MetricsController`);
- the bearer token authenticator, `BearerTokenAuthenticator`.

`data-collector-server` (JPMS module `io.descoped.dc.server`) adds what dc does over HTTP. It requires
`io.descoped.dc.core` for the engine, `io.descoped.dc.dsl` and `io.descoped.dc.dsl.model` for the text of a
specification, and the application. Through its runtime dependencies it puts on the module path every plug-in of
`plugins/`: the content stores `rawdata` and `discarding`, the query language `css`, the fetcher `browser`, the
connector `sharepoint`, the store of host state `postgres` and the OData and OpenAPI readers of API documents (`odata`,
`openapi`). It also puts there the providers of rawdata-client (`filesystem`, `gcs`, `postgres`, `s3`) and the secrets
providers (`safe-configuration`, `mounted`, `google-secret-manager`, `aws-secrets-manager`). None of them is
`requires`d: the API modules declare `uses`, so they resolve. A plug-in of `plugins/` that no setting or specification
names does nothing.

## Where things are

| Path | What it holds |
|---|---|
| `data-collector-server-base/src/main/java/io/descoped/dc/server/base/UndertowApplication.java` | Makes the components, services and controllers, the handler chain and the Undertow server; starts and stops them. |
| `data-collector-server-base/.../server/base/Configurations.java` | The configuration sources: properties resources, environment variables, system properties, fixed values. |
| `data-collector-server-base/.../server/base/ServiceProviderDiscovery.java` | Finds the classes named in `META-INF/services` files, with ClassGraph. |
| `data-collector-server-base/.../server/base/InjectionParameters.java` | What a constructor may be given, by type, and the making of an instance with it. |
| `data-collector-server-base/.../server/base/spi/` | `Component`, `Service`, `Controller`, `Authenticator`, `HttpMethod`. |
| `data-collector-server-base/.../server/base/controller/` | `DispatchController`, `PingController`, `HealthController`, `MetricsController`, `CORSHandler` with `CorsPolicy`, and `PathDispatcher` with its helpers. |
| `data-collector-server-base/.../server/base/security/` | `AuthenticationHandler`, `BearerTokenAuthenticator`. |
| `data-collector-server-base/.../server/base/health/` | `HealthResourceFactory` and the health sections of the application. |
| `data-collector-server-base/.../server/base/metrics/MetricsApplicationResource.java` | The gauges `dc_application_since` and `dc_application_uptime`. |
| `data-collector-server-base/src/main/resources/META-INF/services/` | The base's two controllers and its authenticator. |
| `data-collector-server/src/main/java/io/descoped/dc/server/Server.java` | The main class. |
| `data-collector-server/.../server/ServerStop.java` | How long a service waits for its work when the server stops. |
| `data-collector-server/.../server/PrettyJson.java` | The JSON of the server's answers, with two spaces. |
| `data-collector-server/.../server/CheckSpecifications.java` | The image's second command, the check of specification files. |
| `data-collector-server/.../server/DraftSpecification.java` | The image's third command, the draft of a specification from an API document. |
| `data-collector-server/.../server/task/` | `TaskController`, `TaskSettings`, `WorkerService`, `WorkManager`. |
| `data-collector-server/.../server/specification/` | `SpecificationController`, `SpecificationBody`, `DryRunBody`, the answers and `DiagnosticPlaces`. |
| `data-collector-server/.../server/language/LanguageController.java` | `/language`. |
| `data-collector-server/.../server/limits/` | `LimitsController`, `HostStateComponent`, `LmdbHostStateStore`. |
| `data-collector-server/.../server/plugins/` | `Plugins`, the folder of plug-ins; the API's `PluginLoader` loads each. The one package the module does not export. |
| `data-collector-server/.../server/content/` | `ContentStoreComponent`, `TopicClaims`, `TopicDumpService`. |
| `data-collector-server/.../server/integrity/`, `.../server/recovery/` | The integrity check and the recovery of topics. |
| `data-collector-server/.../server/db/` | `LmdbEnvironment` and the helpers of the LMDB indexes. |
| `data-collector-server/.../server/ssl/` | `BusinessSSLResourceComponent`, the certificate bundle of a secrets provider. |
| `data-collector-server/src/main/resources/application-defaults.properties` | The server's defaults. |
| `data-collector-server/src/main/resources/META-INF/services/` | The server's components, services and controllers. |
| `data-collector-server/src/main/resources/log4j2.xml`, `log4j2-logstash.xml`, `log4j2-check.xml` | The logging of the server, of the image's JSON logs, and of the check. |
| `data-collector-server/Dockerfile`, `docker/` | The image and the files it adds: `java.args`, `check.args`, `draft.args`, the image's defaults and `SplitModulePath.java`. |
| `data-collector-server/compose.yaml`, `compose.*.yaml`, `compose/` | The stack for a developer's machine and its setups, which the root's `justfile` starts ([operations](../user/operations.md#the-stack)). |

## How the server starts and stops

`Server.main` ignores its arguments. It does this, in this order:

1. When the environment variable `LOGBACK_CONFIGURATION_FILE` is set, it sets the system property
   `log4j.configurationFile` to its value. It installs the bridge from `java.util.logging` to SLF4J.
2. It builds the configuration (`Server.configuration()`, see [The configuration](#the-configuration)).
3. It loads and installs the plug-ins of the folder of plug-ins (`Plugins.load(configuration).install()`, see
   [The plug-ins](#the-plug-ins)). This comes before anything looks a provider up. A plug-in that cannot be installed
   throws `PluginException`, and the server does not start.
4. It calls `UndertowApplication.initializeUndertowApplication(configuration)`, which makes every part (see
   [How the application is made](#how-the-application-is-made)). It opens no port.
5. It adds a shutdown hook, which logs `ShutdownHook triggered..` and calls `application.stop()`.
6. It calls `application.start()`. Undertow opens the port, then each service is started in the order it was found,
   and the status of the application becomes `RUNNING`. It logs `Server started in ...ms..`.
7. The main thread joins itself, so it waits until it is interrupted.

Steps 5 to 7 are in a `try`, and its `finally` calls `application.stop()`. When the main thread is interrupted, the
interrupt is kept and set again after the stop.

`UndertowApplication.stop()` sets the status `SHUTTING_DOWN`, stops Undertow, stops each service in the order it was
found, closes each component in the order it was made, sets the status `SHUTDOWN` and logs `Leaving.. Bye!`. The
services wait for their work. `WorkerService.stop()` asks every running task to end and waits for all of them, and
`IntegrityCheckService` and `RecoveryService` do the same with their jobs. Each waits at most
`data.collector.worker.stop-timeout` (`PT30S` when it is not set), which `ServerStop.timeout` reads with
`ConfigurationDuration` when the service is made, so a value that is not an ISO-8601 duration, or is below zero,
fails the start. The content stores and the store of host state are components, so they are closed after the work
that writes to them has ended.

When the container is stopped, the signal reaches `java`, the process of the container, and the hook runs. Seen with
the image `data-collector:docs` (the debug variant) and `docker stop`, the last lines of the log are these, and the
process ends with 143:

```
01:51:57.137 [Thread-0] WARN  Server - ShutdownHook triggered..
01:51:57.138 [Thread-0] INFO  undertow - stopping server: Undertow - 2.4.4.Final
```

`Leaving.. Bye!` is not among them. log4j2 has a shutdown hook of its own, which runs at the same time as the
server's and stops the logging.

This is the start of the same image, with the bearer token given as a file through the secrets provider `mounted`
(see [Authentication](#authentication)) and no plug-in in the folder of plug-ins. Each line starts with the time, the
thread `[main]` and `INFO`, which are left out here with the colour codes; a line of another thread keeps its name.
`io.descoped.dc.` is left out of the class names:

```
UndertowApplication - Initializing Data Collector server ...
UndertowApplication - Registered component: server.ssl.BusinessSSLResourceComponent
RawdataContentStoreProvider - Content store: rawdata
RawdataContentStoreProvider - Rawdata client provider: memory
RawdataContentStoreProvider - Rawdata encryption enabled: false
UndertowApplication - Registered component: server.content.ContentStoreComponent
RawdataContentStoreProvider - Content store: rawdata
RawdataContentStoreProvider - Rawdata client provider: memory
RawdataContentStoreProvider - Rawdata encryption enabled: false
UndertowApplication - Registered component: server.recovery.RecoveryContentStoreComponent
[dc-host-limits-store] LmdbEnvironment - Create Lmdb database with numberOfDbs: 3, size: 52428800
UndertowApplication - Registered component: server.limits.HostStateComponent
UndertowApplication - Registered service: server.task.WorkerService
UndertowApplication - Registered service: server.integrity.IntegrityCheckService
UndertowApplication - Registered service: server.recovery.RecoveryService
UndertowApplication - Registered controller: /tasks ->  server.task.TaskController
UndertowApplication - Registered controller: /check-integrity ->  server.integrity.IntegrityCheckController
UndertowApplication - Registered controller: /recovery ->  server.recovery.RecoveryController
UndertowApplication - Registered controller: /specifications ->  server.specification.SpecificationController
UndertowApplication - Registered controller: /language ->  server.language.LanguageController
UndertowApplication - Registered controller: /limits ->  server.limits.LimitsController
UndertowApplication - Registered controller: /health ->  server.base.controller.HealthController
UndertowApplication - Registered controller: /metrics ->  server.base.controller.MetricsController
Capability - OpenSSL 3.5.10: available [RANDOM, SHA_256, AES_256_GCM, PBKDF2, ARGON2ID, RSA, EC_P256, ...]
UndertowApplication - Authentication provider: bearer
undertow - starting server: Undertow - 2.4.4.Final
xnio - XNIO version 3.8.16.Final
nio - XNIO NIO Implementation Version 3.8.16.Final
UndertowApplication - Starting: server.task.WorkerService
UndertowApplication - Starting: server.integrity.IntegrityCheckService
UndertowApplication - Starting: server.recovery.RecoveryService
UndertowApplication - Started Data Collector. PID 1
UndertowApplication - Listening on 0.0.0.0:9990
Server - Server started in 1935ms..
```

The `rawdata` content store logs twice, once for each content store component. The line of `Capability` is the
guarded memory of the secrets client, which reads the token; its list of what OpenSSL offers is cut short here. The
authenticator is chosen after the controllers are made, so a server without its token has opened its stores before it
fails. A plug-in in the folder of plug-ins adds one line before all of these, `Plugins - Plug-in <folder>: <what it
gives>`.

## The configuration

`Server.configuration()` builds a `DynamicConfiguration` (dynamic-configuration 3) from six sources. A later source
wins over an earlier one. `CheckSpecifications` reads the same sources.

| Order | Source | What it reads |
|---|---|---|
| 1 | `Configurations.propertiesResource("application-defaults.properties")` | Every match on the class path and the module path, a later one winning: the server's defaults in its jar. Then the file of that name in the working directory, when it is there: the image's defaults, `/opt/dc/application-defaults.properties`. |
| 2 | `Configurations.propertiesResource("/conf/application-defaults.properties")` | The file `/conf/application-defaults.properties`. |
| 3 | `Configurations.propertiesResource("/conf/application.properties")` | The file an operator writes, `/conf/application.properties`. |
| 4 | `Configurations.propertiesResource("/conf/application-override.properties")` | The file `/conf/application-override.properties`. |
| 5 | `Configurations.environment("DC_")` | Every environment variable that starts with `DC_`, as a key without the prefix: `DC_data.collector.server.port` sets `data.collector.server.port`. |
| 6 | `Configurations.systemProperties()` | Every system property. |

dynamic-configuration 3 by itself reads only the first class path match of a resource, lets the environment and the
system properties set only keys that a file declares, and resolves `${key}` references. `Configurations` keeps dc's
own rules instead. Every match is read, an environment variable or a system property may set any key, and every
source says it is `secret()`, so the library takes each value literally and never resolves `${`. A value of the
configuration is a literal; a specification's `${name}` is never filled from it. How an operator uses the sources is
in [configuration](../user/configuration.md).

The configuration is read once, when the server starts. Tests and an application that embeds the server build their
own with `DynamicConfiguration.builder()` and `Configurations.values(map)`.

## How the application is made

`UndertowApplication.initializeUndertowApplication(configuration)` reads the port from `data.collector.server.port`,
which must be set (the server's defaults set 9990). The overload `initializeUndertowApplication(configuration, port)`
takes the port itself; port `0` gives a free port, which `getPort()` reports once the server is started. The method does
this, in this order:

1. It registers the JVM and process metrics with Prometheus's default registry, unless
   `data.collector.metrics.jvm.disabled` is `true`, and sets `dc_application_since` to now.
2. It makes the `HealthResourceFactory`, which finds and makes the health sections (see [Health](#health)), and
   gives the configuration to the section `configuration`. The status of the application is `INITIALIZING`.
3. It finds the components, makes each one, calls its `initialize()` and registers it for the next constructors.
4. It finds the services and makes each one. A service whose `isEnabled()` is `false` is dropped: it is never
   started, and no constructor is given it.
5. It finds the controllers and makes each one, keyed by its `contextPath()`, and adds each to the health section
   `contexts`.
6. It chooses and initializes the authenticator, builds the handler chain and the Undertow server with one HTTP listener
   on `data.collector.server.host` (`localhost` when it is not set; the server's defaults set `0.0.0.0`) and the port.
   The status is `INITIALIZED`.

A part that fails to be made stops the start with its exception. What was made before it is not closed, because the
process ends.

`unwrap(Class)` gives the Undertow server, a component or a service by its class. Tests use it to reach a service
of a running server.

```mermaid
flowchart LR
    conf[DynamicConfiguration] --> comp[Components<br/>made and initialized]
    comp --> serv[Services<br/>made, enabled ones kept]
    serv --> ctrl[Controllers<br/>by context path]
    ctrl --> auth[Authenticator<br/>chosen and initialized]
    auth --> undertow[Undertow server<br/>not started]
```

### How the parts are found

`ServiceProviderDiscovery.discover(type)` scans with ClassGraph the class path and the modules of the boot layer that
are not the JDK's, for resources in `META-INF/services` whose name is the type's full name. Each line of each file is
a class name, loaded with `Class.forName`. The classes are kept in the order they are found, once each. Components,
services and controllers are found this way, and they are listed in `META-INF/services` only. `provides` in
`module-info.java` cannot name them, because the module system requires a provider to have a public constructor
without parameters or a `provider()` method, and these parts take constructor arguments. `UndertowApplication` reads
the files itself, so the module system never sees them. The classes of a plug-in layer are not scanned: a plug-in
cannot add a component, a service or a controller.

The order of the files is the order ClassGraph finds them in, and within a file the order of its lines. The base has
files for components and services too, and they are empty. The order matters for components, because a component can
be given only the components made before it, and all of them are the server's. Within a file the order is fixed by
its lines; the order of the base's and the server's files of controllers is ClassGraph's, and in the image the
server's come first, as the log above shows. Controllers are kept by their path, so their order changes nothing.

| File | Classes, in order |
|---|---|
| `io.descoped.dc.server.base.spi.Component` | `BusinessSSLResourceComponent`, `ContentStoreComponent`, `RecoveryContentStoreComponent`, `HostStateComponent` |
| `io.descoped.dc.server.base.spi.Service` | `WorkerService`, `TopicDumpService`, `IntegrityCheckService`, `RecoveryService` |
| `io.descoped.dc.server.base.spi.Controller` | `TaskController`, `IntegrityCheckController`, `RecoveryController`, `SpecificationController`, `LanguageController`, `LimitsController`, and in the base `HealthController`, `MetricsController` |
| `io.descoped.dc.server.base.spi.Authenticator` | `BearerTokenAuthenticator` (in the base) |

`TopicDumpService` is enabled only when `data.collector.dump.enabled` is `true`, which is why the log
above has three services.

### What a constructor is given

`InjectionParameters` holds one instance for each class. `newInstance(type)` takes the public constructors of the
class in the order reflection gives them, and calls the first one whose every parameter type is registered. A class
without a public constructor is made with its declared constructor without parameters. When no constructor fits, it
throws `IllegalStateException` with `Error creating class: <name>. Please check class visibility!`. A parameter type is
matched exactly: a constructor that asks for an interface is not given the class that implements it.

Each kind of part is given what the kinds before it made:

| Kind | Its constructor may take |
|---|---|
| Component | `DynamicConfiguration`, and the components made before it, each by its own class |
| Service | `DynamicConfiguration`, every component, `HealthResourceFactory` |
| Controller | `DynamicConfiguration`, every component, `HealthResourceFactory`, every enabled service |

So `WorkerService(DynamicConfiguration, HealthResourceFactory, BusinessSSLResourceComponent, ContentStoreComponent)`
gets two components and the health resources, and `TaskController(DynamicConfiguration, WorkerService)` gets the
service. A controller whose constructor names a service that is not enabled cannot be made, and the server does not
start.

The four interfaces are small:

| Interface | Methods | The application calls |
|---|---|---|
| `Component extends AutoCloseable` | `initialize()`, `isOpen()`, `getDelegate()`, `close()` | `initialize()` once it is made, `close()` at the stop |
| `Service` | `isEnabled()`, `start()`, `stop()` | `isEnabled()` once it is made, `start()` after the port is open, `stop()` at the stop |
| `Controller extends HttpHandler` | `contextPath()`, `allowedMethods()`, `handleRequest(exchange)` | `handleRequest` for each request under its path |
| `Authenticator` | `name()`, `initialize(configuration)`, `authenticate(exchange)`, `challenge()` | `authenticate` for every request |

`allowedMethods()` is shown in the health section `contexts` and is not enforced. Each controller checks the method
itself.

## The handler chain

Every request passes the same handlers:

```mermaid
flowchart LR
    req[Request] --> cors{CORSHandler<br/>when data.collector.server.cors.allow.origin is set}
    cors -->|preflight that matches| pre[204 with the CORS headers]
    cors -->|other| authn[AuthenticationHandler]
    authn -->|refused| u401[401 with WWW-Authenticate]
    authn -->|accepted| path[Undertow PathHandler, prefix /]
    path --> disp[DispatchController]
    disp -->|/ping| ping[PingController, 200]
    disp -->|first segment of a controller| ctrl[The controller]
    disp -->|any other| nf[404]
```

### Routing

`DispatchController` takes the first segment of the request path, `/` and the text up to the next `/`, and looks it
up in the controllers by their context path. The match is exact: `/tasksx` and `/` are 404, `/tasks/abc` goes to the
controller of `/tasks`. `/ping` is answered by `PingController` with 200 before the controllers are looked at, so
`/ping/any` is 200 too. `RoutingTest` holds this.

So a context path is one segment. The controllers are kept in a `TreeMap` by context path, and a second controller
with the same path replaces the first without a word; both are listed in the health section `contexts`.

What a controller does with the rest of the path is its own. Most compare the path and the method by hand, and answer
400 for a method or a path they do not serve. `RecoveryController` uses `PathDispatcher`, which binds a path template
with `{variable}` elements and an `HttpMethod` to a callback that returns the status code:

```java
dispatcher = PathDispatcher.create();
dispatcher.bind("/recovery/{topic}", PUT, this::createWorker);
dispatcher.bind("/recovery", GET, this::getWorkerList);
dispatcher.bind("/recovery/{topic}", GET, this::getWorkerSummary);
dispatcher.bind("/recovery/{topic}", DELETE, this::cancelWorker);
```

The callback gets a `PathHandler`, with the exchange and the values of the variables (`handler.parameters()`).
`dispatch` throws when no binding matches; `RecoveryController` logs it and answers 400. `HttpMethod` has `PUT`,
`POST`, `GET`, `DELETE` and `OPTIONS`, so a `HEAD` to `/recovery` is 400 too. `PathDispatcher.escaped` writes the
control characters of a path as `\uXXXX` in its messages, so a path cannot add lines to the log
(`PathDispatcherEscapeTest`).

`AuthenticationHandler` moves the exchange off Undertow's I/O thread (`exchange.dispatch(this)`) before it calls the
authenticator, so the authenticator and every controller after it run on a worker thread of Undertow and may block.
A body is a different matter: Undertow may call a receiver's callback on the I/O thread when the body was not all
there at the first read. `SpecificationBody.receive` dispatches again in that case, and a new controller that reads a
body does the same.

### Authentication

Every endpoint requires authentication, `/ping`, `/health` and `/metrics` among them. `UndertowApplication` loads the
providers of `Authenticator` with `ServiceLoader`, from its own class loader, and uses the one whose `name()` is
`data.collector.server.authentication.provider` (`bearer` when it is not set). No provider of that name, or two of them,
stops the start (`AuthenticatorSelectionTest`). The chosen provider's `initialize(configuration)` throws
`IllegalStateException` when its configuration is incomplete, so the server never runs without authentication.

`BearerTokenAuthenticator` (`bearer`) accepts a request whose `Authorization` header is `Bearer <token>` with the
server's token, the word `Bearer` in any case and the token without the spaces around it. The token is a secret.
`data.collector.server.authentication.bearer.secret` names it, and it is read with the secrets client of the provider
`data.collector.server.authentication.secrets.provider` names, configured by the keys under
`data.collector.server.authentication.secrets.` (and its guarded memory by
`data.collector.server.authentication.safe.`). One final line break is left out. A token shorter than 32 bytes stops the
start. Only the SHA-256 digest of the token is kept, made in guarded memory, and the secret is closed at once. A
request's token is hashed and compared with `MessageDigest.isEqual`, in constant time. A refused request gets 401 with
`WWW-Authenticate: Bearer realm="data-collector"`. No message names the token. The operator's side of the token is in
[security](../user/security.md).

The test server of `data-collector-testutils` (`TestServer`) uses a second provider, `TestAuthenticator` (`test`),
with a token of its own, and gives it to its `TestClient`.

### CORS

CORS is off unless `data.collector.server.cors.allow.origin` is set. Its value is a comma-separated list of regular
expressions, each matched against the whole `Origin` header. `CORSHandler` then wraps the authentication handler, so a
preflight is answered before authentication. It follows the resource processing model of the W3C CORS document:

- A request without an `Origin` header goes on unchanged.
- An `OPTIONS` request is a preflight. When its origin matches, its `Access-Control-Request-Method` is in
  `data.collector.server.cors.allow.methods` (default `POST,GET,PUT,DELETE,HEAD`) and each of its
  `Access-Control-Request-Headers` is in `data.collector.server.cors.allow.headers` (default
  `Content-Type,Authorization`), it is answered 204 with the allowed origin, methods and headers and
  `Access-Control-Max-Age` from `data.collector.server.cors.allow.max-age` (default `PT15M`, sent in whole seconds).
- Any other request with a matching origin gets `Access-Control-Allow-Origin` with its origin, `Vary: Origin` and
  `Access-Control-Expose-Headers`, and goes on to authentication.
- `data.collector.server.cors.allow.credentials` set to `true` adds `Access-Control-Allow-Credentials: true`.

A request that does not match goes on to authentication without CORS headers, and a browser refuses its answer.
`CORSHandlerTest` holds the handler.

### Health

`HealthResourceFactory` scans the class path and the modules of the boot layer, in packages under `io.descoped.dc`,
for classes that implement `io.descoped.dc.api.health.HealthResource`. It makes each one with its constructor without
parameters, except those annotated `@HealthResourceExclude`, which are made later and added under an id
(`addHealthResource(UUID, resource)`). `WorkerService` adds one `HealthWorkerResource` for each running task this way,
and moves it to the section `worker-history` when the task ends. Every resource is annotated `@HealthRenderPriority`,
whose number orders the sections of `/health`.

| Priority | Section | Class | Shown |
|---|---|---|---|
| 1 | `application` | `HealthApplicationResource` (base) | always |
| 10 | `worker-<id>` | `HealthWorkerResource` (core) | always, one for each running task |
| 15 | `worker-history` | `HealthWorkerHistoryResource` (core) | always |
| 20 | `modules` | `HealthModuleInfoResource` (base) | always |
| 25 | `host-limits` | `HealthHostLimitsResource` (core) | always |
| 26 | `host-state-store` | `HealthHostStateStoreResource` (core) | always |
| 30 | `configuration` | `HealthConfigResource` (base) | with `?config` or `?all`; every value masked |
| 40 | `contexts` | `HealthContextsResource` (base) | with `?contexts` or `?all` |
| 45 | `runtime` | `HealthRuntimeInfoResource` (base) | with `?runtime` or `?all` |
| 50 | `thread-info` | `HealthThreadsResource` (core) | with `?threads` or `?all` |

`HealthController` serves three paths. `GET /health` answers 200 with `status` (`UP` when no resource says it is down;
a resource whose `isUp()` is empty does not count) and the sections the query asks for. `GET /health/alive` is 200.
`GET /health/ready` is 200 when no resource says it is down, else 503. Any other request to `/health` is 400. What the
sections hold is in [operations](../user/operations.md).

### Metrics

`MetricsController` serves `GET /metrics` in the Prometheus text format, from `PrometheusRegistry.defaultRegistry`
(Prometheus's Java client 1.x). With one or more `name[]` query parameters it gives only the metrics of those names.
`GET /metrics/-/healthy` answers `Exporter is Healthy.`. Any other `GET` under `/metrics` gives the metrics too, and
any other method is 400.

The application registers `dc_application_since` (the start time in milliseconds) and `dc_application_uptime` (read at
each scrape) and the JVM and process metrics of the client's `JvmMetrics`, unless
`data.collector.metrics.jvm.disabled` is `true`. Core registers the metrics of the engine, named `dc_client_request_*`,
`dc_content_stream_*`, `dc_host_*`, `dc_pagination_page`, `dc_parallel_entry` and `dc_worker_*`. Each is registered
once in the JVM, so a second application in a JVM (tests) adds none.

## The parts of the server

| Part | Kind | What it does |
|---|---|---|
| `BusinessSSLResourceComponent` | component | When `data.collector.ssl-bundle.secrets.provider` is set, a supplier of the certificate bundle of that secrets provider, which `WorkerService` gives each worker. Else nothing. |
| `ContentStoreComponent` | component | The content store the tasks write to, opened with `ContentStoreProvider.open(data.collector.content.store, configuration)`. Also holds the `TopicClaims` of the integrity check and recovery. |
| `RecoveryContentStoreComponent` | component | A second content store with the same keys, which a recovery writes to, opened with `ContentStoreProvider.openBeside(name, "recovery", configuration)`: the provider keeps apart what two of its stores may not share (`rawdata` buffers in `local-temp-folder` with `-recovery` after it). |
| `HostStateComponent` | component | The store of host state, given to the host limiter the tasks share. |
| `WorkerService` | service | Runs tasks. When it is made it checks the task settings' defaults (`data.collector.task.*`) and the headers dc adds (`HeaderDefaults`), so a wrong value stops the start of the server. |
| `TopicDumpService` | service | When `data.collector.dump.enabled` is `true`, writes the messages of the topic `data.collector.dump.topic` to files under `data.collector.dump.directory`. |
| `IntegrityCheckService` | service | Runs integrity checks of topics, one job per topic. |
| `RecoveryService` | service | Copies a checked topic to another, one message per position. |
| `TaskController` | controller | `/tasks` |
| `SpecificationController` | controller | `/specifications/validate`, `/specifications/dry-run` |
| `LanguageController` | controller | `/language`, `/language/<feature>/<version>` |
| `LimitsController` | controller | `/limits`, `/limits/<host>` |
| `IntegrityCheckController` | controller | `/check-integrity` |
| `RecoveryController` | controller | `/recovery` |

### Tasks

A [task](../glossary.md#task) is a run of a specification on the server. `TaskController` serves `PUT /tasks` (start
one), `GET /tasks` (list the running ones) and `DELETE /tasks/<id>` (end one).

`PUT /tasks` reads its query into `TaskSettings` first, and refuses a wrong one with 400 and a message before it reads
the body. `TaskSettings.of` takes four names as the [task settings](../glossary.md#task-settings): `limit` (a whole
number from 1), `read-ahead` (from 0), `debug` (`true` or `false`) and `previous` (the topic of an earlier crawl, for a
recrawl). Every other name is a value for a parameter of the specification, as text. A name given twice is refused.
The message names the setting or the parameter, never a value. A setting not given is `null`, and the worker takes
its default from `data.collector.task.limit`, `data.collector.task.read-ahead` and `data.collector.task.debug`.

The body is received with `SpecificationBody.receive`: at most `data.collector.server.max-body-bytes` (16 MiB when it is
not set; a larger body is 413 and the connection is closed), always read as UTF-8, and handed on off the I/O thread.
`SpecificationBody.check(file, text, parameters)` reads and checks it, each step only when the one before found no
error:

1. a blank text is the error `specification.empty`;
2. `SpecificationReader.read` reads the text into the model, with `syntax.*` and `model.*` diagnostics;
3. `SpecificationCheck.of(model, parameters)` checks the model, the limits of dc, the compile of its texts and
   queries, and the values given for its parameters. `DiagnosticPlaces` gives each diagnostic its place in the text
   through the reader's `TextPlaces`.

A text with an error is answered 400 with the diagnostics (`DiagnosticsAnswer`), and the log names only their codes.
How the language becomes the model is in [the language in code](language.md), and what the check finds in
[the engine](engine.md).

`WorkerService.createOrRejectTask(model, settings)` then holds one lock for every creation, because two tasks on one
topic may have different specifications. It works out the topic with `Worker.topic(model, parameters,
configuration)`, without building a worker. When a running task holds that topic or its page topic, or holds the
topic `previous` names, the task is refused and the answer is 409. Otherwise it builds a `Worker` with the
configuration, the content store, the task's settings and parameters, and `shareHostLimits()`, so that every task
presses a host together with the others through the JVM's host limiters. A specification that names a certificate
bundle gets the bundle supplier of `BusinessSSLResourceComponent`, or a certificate factory of the directory
`data.collector.certs.directory`; with neither it is refused. `WorkManager.run` starts the worker with `runAsync()`,
which runs it on a thread of its own, and keeps it with the topics it holds. The answer is 201. With
`data.collector.print-specification` set to `true` the worker logs the specification it runs when it is built, as the
model's text with the values of secrets masked.

A `PlanException` or an `UnresolvedNameException` while the worker is built becomes a
`RefusedSpecificationException` and a 400 with its diagnostics. A `ParameterException` (a default that cannot be
evaluated, a topic that is no topic name) is 400 with its message, which names the parameter and never a value. Any
other failure is the server's.

When the worker starts and finishes, its `WorkerObserver` calls `WorkerService`, which adds and removes the task's
health section and the engine observer of its monitor, under a lock of the specification's id. `DELETE /tasks/<id>`
calls `Worker.terminate()`, and answers 200, or 400 when no running task has the id.

The stream a worker writes, its pages and its resume are in [the engine](engine.md).

### Validation and dry run

`SpecificationController` serves two paths. Both read the body as `PUT /tasks` does and neither creates a task, opens
a topic or sends a request to a source.

`POST /specifications/validate` reads its query with `TaskSettings.of`, so the values of parameters are checked as a
task's are, and runs `SpecificationBody.check` on the body. It answers 200 with the diagnostics, also when the text
has errors, because the request was understood.

`POST /specifications/dry-run?function=<id>` reads a JSON body (`DryRunBody`: the specification's text, a saved
response, the values of its parameters and the arguments of the function), checks the specification, and calls
`DryRun.run`, which tries the function the query names against the saved response on the engine's own steps. A
[dry run](../glossary.md#dry-run) sees none of the server's configuration, so no configuration value reaches its
answer. The controller gives it only four keys: the server's secret headers (`Masking.SECRET_HEADERS_KEY`), and the
`User-Agent`, contact and `Accept-Language` keys of `HeaderDefaults`.

### The language and the limits

`LanguageController` serves `GET /language`, the features of the language this server has
(`LanguageFeatures.installed()`: the core, the built-in features, and each query language, provider of functions,
signers or fetchers, and connector, plug-ins among them), each with its version, kind, title and the path of its
document. `GET /language/<feature>/<version>` gives the JSON document of the version the server has when it reads a text
written for the one asked for (`LanguageFeatures.reading`), written by `FeatureDocument`. A feature or version it does
not have is 404 with the list.

`LimitsController` serves `GET /limits`, `GET /limits/<host>` and `DELETE /limits/<host>`: the state of the host limiter
the tasks share, the hosts its store keeps, and the end of a block or a hold of a budget in force. Its answers hold host
names and numbers only. On a shared store, each host with a budget in force also shows how the budgets are divided: this
instance's allotment from its memory, and what the store keeps of the budget's window (`HostStateStore.read`, one read
of the host's units key for the whole host, which renews, grants and counts nothing); a read that fails is shown as
`"storeRead": false` and counted as any failure of the store is. The health section `host-limits` never reads the store
for it (`HostLimits.hosts()`; the controller asks `HostLimits.hosts(true)`). The host limiter itself is in
[the engine](engine.md).

Both controllers take no constructor argument and read their state for each request.

### The store of host state

The host limiter keeps what it learned of a host, and a block, in a store of host state, so that they outlive a
restart. `HostStateComponent` opens it when the application is made, before any task can run, and gives it to the
limiter with `HostLimits.useStore(store, forget, egress, lease)`:

- `data.collector.limits.store` empty or `local` opens `LmdbHostStateStore`, the server's LMDB;
- any other value names a provider of `HostStateStoreProvider`, such as `postgres` of
  `data-collector-limits-postgres`, which several instances of dc can share;
- `data.collector.limits.egress` names the egress this instance sends from, and `data.collector.limits.lease` how
  often a lease is renewed (an ISO-8601 duration, `PT10S` when it is not set);
- `data.collector.limits.forget` is read as a run reads it.

A store that cannot be opened, a name no provider gives, a name two providers give, a provider that cannot be made
(named by its class) or a setting not of its form stops the start. An LMDB database the store cannot read, as a
damaged disk leaves it, stops the start with a message that names `_host-limits` under `data.collector.lmdb.directory`
and says that removing it starts the server without what the limiter learned and without the blocks in force; the
store is never made anew by itself. At the stop, the component releases the store from the limiter, which writes what
it learned since it last wrote, and closes it. It is the last component, so this happens after the tasks have ended.

`LmdbHostStateStore` is one LMDB environment in the directory `_host-limits` under the directory of the integrity
check's indexes (`data.collector.lmdb.directory`, `/var/lib/dc/lmdb` in the image). No topic can be named
`_host-limits`, so no integrity check removes it. It has two databases: `host-limits`, keyed by the host name, each
value in the versioned form `HostStateForm`, and `host-leases`. Every write is one write transaction, committed before
it returns. It keeps at most `data.collector.limits.hosts-kept` hosts (10 000), and drops the one written longest ago
first. LMDB ties a transaction to its thread, and a virtual thread may move between carriers, so every read and write
runs on one platform thread of the store's own, `dc-host-limits-store`. One process opens a directory once: a second
server in the JVM on the same directory shares the store, with the settings of the first.
`LmdbHostStateStoreContractTest` and `HostStateRestartTest` hold it, and it passes `HostStateStoreContract` like every
store of host state ([plug-ins](plugins.md)). How an operator deploys a shared store is in
[operations](../user/operations.md).

### The plug-ins

`Plugins` loads the plug-ins of the folder `data.collector.plugins.directory` names (`/opt/dc/plugins` in the image,
which holds only the plug-ins of others: the plug-ins of this repository are on the server's module path). None are
loaded when the key is not set, blank, or names a folder that is not there; a value that is no path, or names a file,
stops the start. Each folder in it is one plug-in, its jar and the libraries it brings, directly in the folder: a folder
inside a plug-in's folder is refused. Hidden entries are skipped and the folders are taken in the order of their names.

`Plugins.load` makes everything before anything is installed, so dc starts with every plug-in or with none. It reads
the folders and hands each plug-in's jars to `PluginLoader` (`io.descoped.dc.api.internal`, which the API exports to
core, the server and the test kit's base alone), the loader the test kit's `PluginCheck` loads a plug-in under test
with, so a plug-in's own test fails where the server would refuse it:

1. The folder must be a folder. A jar directly in it, outside a plug-in's folder, is refused.
2. For each plug-in folder, every jar must be a module. Two jars of one module are refused. A module that dc's boot
   layer has already is taken from dc, and the plug-in's copy is not read.
3. A module that gives a provider of the plug-in API must be a named module, and of dc's modules it may require
   `io.descoped.dc.api` alone.
4. The modules are resolved with dc's boot layer as the parent and defined in one new `ModuleLayer` with one class
   loader, whose parent is the platform class loader. So a plug-in sees the modules it reads and never dc's class
   path, and two plug-ins can bring two versions of one library.
5. Every provider of every kind in the layer is made and asked its name: query languages, providers of functions and
   signers, fetchers, connectors, content stores, stores of host state, processors, readers of API documents and
   engine observers. A name must be unique among dc's own and the other plug-ins' providers of its namespace (the
   features of the language, content stores, stores of host state, processors, readers of API documents); `local` is
   dc's store of host state. A processor's class must be public and its package exported or open to core. A plug-in
   that gives no provider is refused.
6. `LanguageFeatures.check`, which the server gives the loader, checks the providers of the language's features
   together, by core's rules. `PluginCheck` gives a check of its own that needs no engine: the features stand beside
   the built-in ones as one language, none has the name of a feature every server has, and each one's document can be
   written.

Each refusal is a `PluginException` that names the plug-in and the reason, the class of what a provider threw and
never its message. `install()` then hands the layers to `Providers.install`, the one lookup of the plug-in API's
providers, checks the language with them (`LanguageFeatures.installed()`), and logs one line for each plug-in with what
it gives. `install()` must run before dc looks a provider up, which is why `Server.main` calls it first. Plug-ins need
dc on the module path; on the class path `load` refuses them. `PluginsTest` and `PluginServerTest` hold this, with
plug-in jars the tests build (`PluginJars`). Writing a plug-in is in [plug-ins](plugins.md), what its author must know
in [the SDK](sdk.md), and installing one in [operations](../user/operations.md).

### Integrity check and recovery

An integrity check reads every message of a topic and indexes its positions in an LMDB environment of the topic's own
under `data.collector.lmdb.directory` (`LmdbEnvironment`, map size `data.collector.lmdb.max-bytes`, in bytes, at least 1
MiB, 50 MiB when it is not set, which the local store of host state takes too), then writes a summary of the duplicate
positions. It ends when no next message comes within `data.collector.integrity-check.timeout` (`PT15S` when it is not
set). A recovery reads that index and copies the topic to another, one message per position, through
`RecoveryContentStoreComponent`. Both are services with one job per topic, and the controllers start, list, show and
cancel them. A job claims its topics in `TopicClaims` before it starts, and a job whose topic is claimed is refused, so
a check and a recovery never work on one topic at once. The endpoints are in [the REST API](../user/rest-api.md) and
their use in [operations](../user/operations.md).

### The check of specification files

`CheckSpecifications` is a second main class, run in the image with `/opt/dc/check.args`. It installs the plug-ins the
server would, reads each file named as UTF-8, runs `SpecificationBody.check` on it with its path as the file's name,
and prints one line for each diagnostic, or `<path>: valid`. Its exit status is 0 when no file has an error, 1 when one
has, 2 for a wrong call (no file, a file that cannot be read, a plug-in that cannot be installed) and 3 when the check
itself failed. It sets `log4j2-check.xml`, which logs warnings and errors on standard error only, so standard output
holds the result. It starts no server and opens no port, topic or connection. `CheckSpecificationsTest` holds it.

### The draft from an API document

`DraftSpecification` is a third main class, run in the image with `/opt/dc/draft.args` and from `just draft` ([Drafting
from an API document](../user/drafts.md)). It installs the plug-ins as the check does, reads the one file named (at most
`ApiDocument.MOST_BYTES`, 64 MiB), and chooses the reader (`ApiDocumentReader`, found with `Providers`) that knows the
document by its first 4,096 bytes, or the one `--reader` names. Its other options are `--service <url>`, `--resource
<path>` (more than once), `--id <ID>` and `--topic <topic>`. Without `--resource` it prints the reader's `resources`.
With them it reads the outline (`read`), drafts with `SpecificationDrafts.draft`, prints with the draft's notes
(`SpecificationPrinter.print(model, language, notes)`), and checks the text with `SpecificationBody.check`, as the check
of a file does. The text goes to standard output alone; the draft's warnings and the check's diagnostics to standard
error. Its exit status is the check's: 0, 1 when the check finds an error or the reader refuses the document
(`ApiDocumentException`, whose message it prints), 2 for a wrong call, 3 when the draft failed, with the class of the
failure alone, since a message may hold text of the document. `DraftSpecificationTest` holds it with a reader of its own
and with the OData and OpenAPI readers (`odata`, `openapi`), which the image ships as runtime dependencies of the
server; the readers are held by their plug-ins' tests, and CI drafts with each in each image, nothing mounted (`--reader
openapi` for the OpenAPI document, and a YAML document).

## Extending the server

A new endpoint is a controller, a new long-lived resource is a component, and new background work is a service.
Each is a public class in an exported package of `io.descoped.dc.server` (the module exports every package but
`plugins`), with one public constructor whose parameters are the types the table in
[What a constructor is given](#what-a-constructor-is-given) allows, and one line in the file of its kind under
`data-collector-server/src/main/resources/META-INF/services/`. Nothing goes in `module-info.java`.

This controller is an example, and is not in the code. It answers `GET /task-count` with the number of running tasks.
It takes `WorkerService`, an enabled service, as its constructor argument:

```java
package io.descoped.dc.server.task;

import io.descoped.dc.server.base.spi.Controller;
import io.descoped.dc.server.base.spi.HttpMethod;
import io.undertow.server.HttpServerExchange;
import io.undertow.util.Headers;

import java.util.Set;

/**
 * Serves {@code GET /task-count}: the number of running tasks.
 */
public class TaskCountController implements Controller {

    private static final String PATH = "/task-count";

    private final WorkerService workerService;

    /**
     * Creates the controller.
     *
     * @param workerService the worker service
     */
    public TaskCountController(WorkerService workerService) {
        this.workerService = workerService;
    }

    @Override
    public String contextPath() {
        return PATH;
    }

    @Override
    public Set<HttpMethod> allowedMethods() {
        return Set.of(HttpMethod.GET);
    }

    @Override
    public void handleRequest(HttpServerExchange exchange) {
        if (!"get".equalsIgnoreCase(exchange.getRequestMethod().toString())
                || !PATH.equals(exchange.getRequestPath())) {
            exchange.setStatusCode(400);
            return;
        }
        exchange.setStatusCode(200);
        exchange.getResponseHeaders().put(Headers.CONTENT_TYPE, "application/json");
        exchange.getResponseSender().send("{\"running\":" + workerService.list().size() + "}");
    }
}
```

It is registered with one line added to `META-INF/services/io.descoped.dc.server.base.spi.Controller`:

```
io.descoped.dc.server.task.TaskCountController
```

A test starts the server of `data-collector-testutils` with `TestServerExtension`, as `RoutingTest` does, and calls
the endpoint with its `TestClient`, which sends the test server's token:

```java
@ExtendWith(TestServerExtension.class)
class TaskCountControllerTest {

    @Inject
    TestClient client;

    @Test
    void thatNoTaskRuns() {
        assertEquals("{\"running\":0}", client.get("/task-count").expect200Ok().body());
    }
}
```

What a new part keeps:

- A context path is one segment that no other controller has, and not `/ping`.
- A controller answers a method or a path it does not serve itself, with 400 as the others do. It runs on a worker
  thread and may block, but a body is read with `SpecificationBody.receive` or with the same care for the I/O thread.
- An answer never shows a secret, a configuration value or the text of a specification, and a log line names codes
  and classes, never what a request sent. `PrettyJson.of` writes JSON with two spaces, as the other controllers do.
- A component that needs another lists it as a constructor parameter, and its line comes after that component's line.
  A component that holds work's output (a store) is closed after the services, so its work has stopped.
- A service waits for its work at its stop with `ServerStop.await(futures, ServerStop.timeout(configuration))`.
- A configuration key it reads is under `data.collector.`, in lower case words joined by `-`, and a duration is read
  with `ConfigurationDuration` as one ISO-8601 value. `ConfigurationKeysTest` finds each key the code reads and holds
  its form ([configuration](../user/configuration.md#the-form-of-a-key)), and the key gets its line in that
  document.
- A health section is a `HealthResource` in a package under `io.descoped.dc`, annotated `@HealthRenderPriority`, with
  a constructor without parameters. A metric is registered once, in a static field, with Prometheus's default
  registry.
- An `Authenticator` is different: it is a real service provider, with `provides` in its module's `module-info.java`
  and a line in `META-INF/services/io.descoped.dc.server.base.spi.Authenticator`, a public constructor without
  parameters, and a `name()` no other provider has. It is chosen with `data.collector.server.authentication.provider`.

A plug-in cannot add any of these. It gives providers of the plug-in API ([plug-ins](plugins.md)).

## The image's build

The image is built from what Maven has built, with the module's directory as the context. `just image` builds it, the
regular variant unless another is named, as `data-collector:<variant>`:

```sh
./mvnw -pl data-collector-server -am package -DskipTests
docker build --tag data-collector:debug --target debug data-collector-server
```

The regular image is the last stage, built when no target is named (`docker build -t data-collector
data-collector-server`); `--target distroless` and `--target debug` build the other two. Building and pushing the
release images is in [Releasing](../releasing.md), and running them in [operations](../user/operations.md). CI's job
`Images` builds and checks the three on every build ([the build](build.md#ciyml)).

### What Maven prepares

`package` copies the module's runtime dependencies into `target/dependency` (`maven-dependency-plugin`, execution
`image-jars`, scope `runtime`, so no test jar), and builds `target/data-collector-server-<version>.jar`. The Dockerfile
also takes `target/classes/log4j2-logstash.xml`.

### The stages

```mermaid
flowchart LR
    bd[base-distroless<br/>distroless/base-debian13] --> distroless
    bs[base-shell<br/>distroless/base-debian13:debug] --> debug
    bs --> regular
    rt[runtime<br/>eclipse-temurin 27 jdk] -->|/jre| distroless
    rt -->|/jre-debug| debug
    rt -->|/jre| regular
    rt --> app[app<br/>scratch]
    app --> distroless
    app --> debug
    app --> regular
```

| Stage | From | What it does |
|---|---|---|
| `base-distroless` | `gcr.io/distroless/base-debian13`, by digest | Debian 13 with glibc, CA certificates, time zones and OpenSSL 3, and no shell. |
| `base-shell` | `gcr.io/distroless/base-debian13:debug`, by digest | The same with busybox in `/busybox`. |
| `runtime` | `eclipse-temurin:27.0.1.1_4-jdk-resolute`, by digest | Splits the jars into a module path and a class path, finds the JDK modules, links the two Java runtimes, and makes the users and directories. |
| `app` | `scratch` | Puts together what the three images share: `/etc/passwd` and `/etc/group`, `/opt/dc`, and the directories the server writes. |
| `distroless` | `base-distroless` | `/jre` and `app`. |
| `debug` | `base-shell` | `/jre-debug` and `app`. |
| `regular` | `base-shell` | `/jre` and `app`. |

Every base is named by its digest, so a build of one commit starts from the same images; Renovate moves the digests.
The bases are the `base` images and not `base-nossl`, because the Google Secret Manager and AWS Secrets Manager
providers of the secrets client need `libssl.so.3`. glibc is needed by the native libraries of jffi and lmdbjava.

### The runtime: the module path, jdeps and jlink

The `runtime` stage copies `target/dependency/` and the server's jar to `/dc/lib`, and runs these steps in one `RUN`,
with `pipefail` so that a failure stops the build:

1. It unpacks every jar into one directory without the `module-info.class` files and `META-INF`, and runs
   `jdeps --ignore-missing-deps --print-module-deps` on it. jdeps cannot resolve the jars as modules (some have no
   valid module name, some require a module statically that is not there), so it reads their classes.
2. `docker/SplitModulePath.java` moves the jars that are not on the server's module path from `/dc/lib` to
   `/dc/classpath`. The module path holds `io.descoped.dc.server`, every module it requires (static requires too, when
   the jar is there), and the providers of the services these modules use, as Maven Surefire runs the tests.
3. It adds the JDK modules that the descriptors of the module path require (methanol requires `jdk.httpserver`), and
   the JDK modules a plug-in may need whether dc uses them or not: `java.logging`, `java.management`, `java.naming`,
   `java.net.http`, `java.security.jgss`, `java.security.sasl`, `java.sql`, `java.transaction.xa`, `java.xml`,
   `java.xml.crypto`, `jdk.crypto.cryptoki`, `jdk.crypto.ec`, `jdk.unsupported`. This list and the API's
   `PluginLoader.JDK_MODULES`, with `java.base`, are one list, which `RuntimeModulesTest` holds; the test kit's
   `PluginCheck` holds a plug-in to it.
4. `jlink` links `/jre` with these and `jdk.charsets` and `jdk.localedata`, with `--strip-debug --no-man-pages
   --no-header-files --generate-cds-archive`, and keeps only the class data sharing archive of the JVM's default
   settings. `java -Xshare:on --list-modules` checks it.
5. `jlink` links `/jre-debug` with the same modules and the modules of diagnostics (`java.instrument`,
   `java.management.rmi`, `jdk.attach`, `jdk.hotspot.agent`, `jdk.jcmd`, `jdk.jdi`, `jdk.jdwp.agent`, `jdk.jfr`,
   `jdk.jstatd`, `jdk.management`, `jdk.management.agent`, `jdk.management.jfr`), keeping the debug information.
   `jcmd -h` checks it.

The same stage adds the user `dc` (10001, home `/var/lib/dc`, no login shell) to the users of the base, and makes
`/rawdata`, `/conf`, `/certs` and `/var/lib/dc` owned by `10001:0`, the first and the last writable by the group, so
any `--user` in group 0 can run the server. Everything under `/opt/dc` is root's, directories 755 and files 644.

The `app` stage puts in `/opt/dc` the jars (`lib`, `classpath`), `java.args`, `check.args`, `draft.args`, the empty
folder `plugins`, `log4j2-logstash.xml` and `docker/application-defaults.properties`, the image's defaults:

```properties
data.collector.plugins.directory=/opt/dc/plugins
data.collector.lmdb.directory=/var/lib/dc/lmdb
data.collector.dump.directory=/var/lib/dc/storage
```

Each image sets `JAVA_HOME=/opt/java`, `DC_HOME=/opt/dc`, `HOME=/var/lib/dc` and
`LOG4J_FILE=/var/lib/dc/application.log`, works in `/opt/dc` as user 10001, declares the volumes `/conf` and `/certs`,
exposes 9990 and 9992, and runs `java @/opt/dc/java.args`. `java` is the process of the container, so the signal that
stops the container reaches it. No remote access (JMX, a debugger) is on in any image; `JAVA_TOOL_OPTIONS` turns it on.

### java.args, check.args and draft.args

`docker/java.args` holds the arguments of the server's `java`:

| Argument | Why |
|---|---|
| `--enable-preview` | The engine uses structured concurrency, a preview API of JDK 27. |
| `-XX:+UseContainerSupport`, `-XX:+StartAttachListener` | The container's limits; `jcmd` can attach. |
| `--enable-native-access=ALL-UNNAMED,io.descoped.safe` | The secrets client keeps secrets in guarded native memory; jffi, on the class path, loads its native library. |
| `--sun-misc-unsafe-memory-access=allow` | lmdbjava calls the memory-access methods of `sun.misc.Unsafe`. |
| `--add-opens java.base/java.nio=lmdbjava`, `--add-exports java.base/sun.nio.ch=lmdbjava` | What lmdbjava reaches in `java.base`. |
| `--add-reads io.descoped.dc.core=ALL-UNNAMED`, `--add-opens io.descoped.dc.core/io.descoped.dc.core=ALL-UNNAMED` | Core's access to the class path. |
| `--add-modules ALL-MODULE-PATH,ALL-SYSTEM` | Every jar of the module path, and every module of the runtime, so a plug-in can require any of them. |
| `--module-path /opt/dc/lib`, `--class-path /opt/dc/classpath/*` | The split of `SplitModulePath`. |
| `--module io.descoped.dc.server/io.descoped.dc.server.Server` | The main class. |

`docker/check.args` has `--enable-preview`, `--enable-native-access=io.descoped.safe`, the same modules, module path
and class path, and `--module io.descoped.dc.server/io.descoped.dc.server.CheckSpecifications`. `docker/draft.args` is
the same with `io.descoped.dc.server.DraftSpecification`. They leave out what only the server's run needs: what
lmdbjava is allowed, core's access to the class path, and the attach listener. They are called with `java`, so they
work in the distroless image, which has no shell:

```sh
docker run --rm --volume "$PWD/spec.dc:/spec.dc:ro" --entrypoint java data-collector @/opt/dc/check.args /spec.dc
docker run --rm --volume "$PWD/metadata.xml:/document:ro" --entrypoint java data-collector \
    @/opt/dc/draft.args /document --resource /users --id USERS
```

### On a developer's machine

`just dev` runs the server without Docker. It builds as `just build` does (`package -DskipTests` on the module and the
modules it needs, `target/dependency` made anew), copies the server's jar into `target/dependency`, splits the jars with
`SplitModulePath` into `target/dependency` and `target/classpath`, and starts `Server` with the arguments of
`docker/java.args` and this build's paths, without `-XX:+UseContainerSupport`, which only a JVM on Linux knows. It gives
the server the token of the stack, the secret file `data-collector-server/local/secrets/bearer-token` through the
provider `mounted`, made the first time by `just token` (readable by this machine's user only).

`just up` starts the stack of `compose.yaml`: the image built from this checkout, run as this machine's user in group
0, so what it writes to `local/` is that user's, its ports published on 127.0.0.1 only, the token as a compose secret
in `/run/secrets`, and `local/certs` mounted on `/certs` as the directory of certificate bundles
(`data.collector.certs.directory=/certs`). `just jmx` starts its server again with JMX remote on 9992, without
authentication or TLS. `just check <files>` and `just draft <file> <options>` build the stack's image,
`data-collector:dev` (or the one `DC_IMAGE` names), and run its check or its draft command on files of the checkout.

## Tests

The tests of `data-collector-server-base` are in its module: `AuthenticationTest` and `AuthenticatorSelectionTest`
(the token, its secret, the choice of a provider), `CORSHandlerTest`, `MetricsControllerTest`, `MetricsResourcesTest`,
`HealthModuleInfoResourceControllerTest`, `PathParserTest`, `PathPredicateAndTreeMapTest`,
`PathDispatcherEscapeTest` and `ServiceProviderDiscoveryTest`.

The tests of `data-collector-server` start the test server of `data-collector-testutils` (`TestServerExtension`), which
is the same `UndertowApplication` with the server's parts, on a free port, with a test authenticator. The tasks they
run read the event feed of `data-collector-testutils` (`EventFeed`: pages of entries in JSON or XML, each entry's
document, a large array), a source of the test kit's kind that a test serves on a host of its own. Among them, by
package:

| Package | Tests |
|---|---|
| `server` | `RoutingTest` (the first segment, UTF-8 bodies), `CheckSpecificationsTest`, `DraftSpecificationTest`, `ConfigurationKeysTest` (every key of dc under `data.collector.`, in one form), `TopicValidationTest`, `DockerServerTest` |
| `task` | `TaskControllerTest`, `TaskSettingsTest`, `WorkerServiceTest`, `WorkerServiceLifecycleTest`, `WorkManagerTest`, `WorkerHealthResourcesTest`, `SharedTopicPinsTest` |
| `specification` | `SpecificationAnswerTest`, `DryRunEndpointTest`, `BodyLimitTest`, `DiagnosticPlacesTest` |
| `language` | `LanguageControllerTest`, `DcFeaturesTest` (the features every server has beside the built-in ones are the test kit's `FeatureDocuments.dcFeatures()`) |
| `limits` | `LimitsControllerTest`, `LimitsSharesTest` (the shares of a budget in `GET /limits`), `LmdbHostStateStoreContractTest`, `HostStateRestartTest` |
| `plugins` | `PluginsTest`, `PluginServerTest`, `RuntimeModulesTest` (the image's JDK modules for plug-ins) |
| `content` | `CrashResumeTest`, `StopDuringPublishTest`, `InterruptedThreadTest`, `WorkerClosesWhatItOpenedTest`, `DisagreeingMarksPinsTest`, `TopicClaimsTest`, `TopicDumpServiceTest`, `TopicDumpFileNameTest` |
| `db` | `LmdbEnvironmentTest`, `SequenceKeyTest`, `DirectByteBufferPoolTest` |
| `integrity`, `recovery` | `IntegrityCheckTest`, `IntegrityCheckServiceTest`, `IntegrityCheckJobsTest`, `IntegrityCheckJobSummaryTest`, `RecoveryTest`, `RecoveryServiceTest` |

The test servers keep their LMDB under `target/test-server`, and the first of them in a JVM removes `_host-limits`
there, so a build starts with no host state. The module's Surefire `argLine` adds what the tests need beyond the
server's arguments: what lmdbjava reaches, `java.net.http` for the test client, and `java.compiler`, `jdk.compiler` and
`jdk.httpserver` for the tests that build plug-in jars. How CI starts the three images is in [the build](build.md).

## Rules to keep

- Every endpoint requires authentication. A new controller is behind `AuthenticationHandler` by being a controller;
  nothing is added in front of it.
- CORS is off unless `data.collector.server.cors.allow.origin` is set, and no image turns on JMX or a debugger.
- Configuration is read through `Configurations`, and values are literal. Every key of dc is under `data.collector.`,
  in one form (`ConfigurationKeysTest`).
- Components, services and controllers are listed in `META-INF/services` only. A provider of the plug-in API is
  looked up through `Providers` only.
- The plug-ins are installed before anything looks a provider up, all or none.
- An answer, a log line or an exception message never holds a secret, a configuration value, the text of a
  specification or a request's body. The configuration in `/health` is masked.
- The image runs on JDK 27 with preview features and native access for `io.descoped.safe`, in `java.args`,
  `check.args`, `draft.args` and the `justfile`'s recipe `dev` alike. `/opt/dc` is root's and not writable by the
  server, and what it writes goes to `/var/lib/dc` or `/rawdata`.

## What is not finished or known to be wrong

Not finished: `DELETE /tasks/<id>` with an id that is not a UUID answers 500. `WorkerService.cancelTask` calls
`UUID.fromString`, whose `IllegalArgumentException` reaches Undertow, which logs `UT005071: Undertow request failed`
with the stack trace. Seen with the image: `DELETE /tasks/nope` was 500.

Not finished: `UndertowApplication.stop()` closes the components in the order they were made, and a component whose
`close()` throws stops the stop: the components after it are not closed and the status does not become `SHUTDOWN`.
`stop()` has no guard against a second call, and `Server.main` calls it from the shutdown hook and from its `finally`
when the start fails.

Not finished: the Dockerfile's comment says the server reads the certificates in `/certs`. The server reads a
directory of certificate bundles only when `data.collector.certs.directory` names one, and the image's defaults do not
set it. The stack of `compose.yaml` mounts `local/certs` on `/certs` and sets it.
