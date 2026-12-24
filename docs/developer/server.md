---
title: "The server"
description: "The Undertow application, the server's parts, how to add one, and how the server's image is built."
order: 9
---

# The server

This page explains the code of the two modules that make dc a server, `data-collector-server-base` and
`data-collector-server`, and how its image is built. It is for developers who change or extend the server. How an
operator calls the endpoints is in [The REST API](../user/rest-api.md), how an operator runs the image in
[Running dc](../user/operations.md), and every key in [Configuration](../user/configuration.md).

## What the two modules are for

`data-collector-server-base` (`io.descoped.dc.server.base`) is an Undertow application that has no dependency on
specifications. It provides:

- dc's configuration sources, `Configurations`;
- the application, `UndertowApplication`, which instantiates the parts it discovers and retains them until it stops;
- the four kinds of part, in `io.descoped.dc.server.base.spi`: `Component`, `Service`, `Controller` and
  `Authenticator`, with `HttpMethod`;
- the handlers in front of every controller: CORS, authentication and routing by path;
- the endpoints every server has: `/ping`, `/health` and `/metrics`, and the bearer token authenticator.

`data-collector-server` (`io.descoped.dc.server`) adds dc's HTTP API: tasks, the check and dry run of a
specification, the language, the host limiter's state, integrity checks and recovery. It requires core, the DSL, the
DSL model and the application. Its runtime dependencies put every plug-in of `plugins/` on the module path, with the
service providers of rawdata-client and of the secrets client. None of them is `requires`d: the API modules declare
`uses`. A plug-in that no setting or specification names does nothing.

## Where things are

The base's classes, in `data-collector-server-base/src/main/java/io/descoped/dc/server/base/`:

| Class or package | What it contains |
|---|---|
| `UndertowApplication` | Instantiates the parts, the handler chain and the Undertow server; starts and stops them. |
| `Configurations` | The configuration sources: properties files, environment variables, system properties, fixed values. |
| `ServiceProviderDiscovery` | Finds the classes named in `META-INF/services` files, with ClassGraph. |
| `InjectionParameters` | The types a constructor can take, and the instantiation of a class with them. |
| `spi/` | `Component`, `Service`, `Controller`, `Authenticator`, `HttpMethod`. |
| `controller/` | `DispatchController`, `PingController`, `HealthController`, `MetricsController`, `CORSHandler`, `PathDispatcher`. |
| `security/` | `AuthenticationHandler`, `BearerTokenAuthenticator`. |
| `health/`, `metrics/` | The application's health sections and gauges. |

The server's packages, in `data-collector-server/src/main/java/io/descoped/dc/server/`:

| Class or package | What it contains |
|---|---|
| `Server` | The main class. |
| `CheckSpecifications` | The image's second command, the check of specification files. |
| `DraftSpecification` | The image's third command, the draft from an API document. |
| `ServerStop`, `PrettyJson` | How long a service waits for its work at shutdown; the JSON of the responses. |
| `task/` | `TaskController`, `TaskSettings`, `WorkerService`, `WorkManager`. |
| `specification/` | `SpecificationController`, `SpecificationBody`, `DryRunBody`, `DiagnosticPlaces`. |
| `language/`, `limits/` | `LanguageController`; `LimitsController`, `HostStateComponent`, `LmdbHostStateStore`, `AdmissionController`, `AdmissionService`, `DeclaredHosts`. |
| `plugins/` | `Plugins`, the plug-in folder. The one package the module does not export. |
| `content/` | `ContentStoreComponent`, `TopicClaims`, `TopicDumpService`. |
| `integrity/`, `recovery/`, `db/` | The integrity check, the recovery of topics, and the LMDB helpers. |
| `ssl/` | `BusinessSSLResourceComponent`, the certificate bundle of a secrets provider. |

Beside the code, in `data-collector-server/`: `src/main/resources/application-defaults.properties` (the server's
defaults), `src/main/resources/META-INF/services/` (its parts), the `log4j2*.xml` files, the `Dockerfile` with
`docker/`, and the stack for a developer's machine, `compose.yaml` with its setups
([Running dc](../user/operations.md#the-stack)).

## How the server starts and stops

`Server.main` ignores its arguments. It does this, in this order:

1. When `LOGBACK_CONFIGURATION_FILE` is set, it sets the system property `log4j.configurationFile` to its value. It
   installs the bridge from `java.util.logging` to SLF4J.
2. It builds the configuration ([The configuration](#the-configuration)).
3. It loads and installs the plug-ins of the plug-in folder ([The plug-ins](#the-plug-ins)), before any provider
   lookup. A plug-in that cannot be installed aborts startup.
4. It calls `UndertowApplication.initializeUndertowApplication(configuration)`, which instantiates every part
   ([How the application is made](#how-the-application-is-made)). It opens no port.
5. It adds a shutdown hook, which calls `application.stop()`.
6. It calls `application.start()`. Undertow opens the port, and the services start in the order they were discovered.
7. The main thread joins itself, so it waits until it is interrupted. A `finally` calls `application.stop()`.

`UndertowApplication.stop()` stops Undertow, stops each service in discovery order, and closes each component in
instantiation order. Each service waits for its work: `WorkerService` asks every running task to end, and the
integrity check and recovery wait for their jobs. Each waits at most `data.collector.worker.stop-timeout` (the
default is `PT30S`). The content stores and the host state store are components, so they close after the work
that writes to them has ended.

Not finished: a component whose `close()` throws aborts the shutdown, so the components after it are not closed.
`stop()` has no guard against a second call, and `Server.main` calls it from the shutdown hook and from its
`finally` when startup fails.

This is the image's startup, with the bearer token given as a file through the secrets provider `mounted`, from
`docker logs`. The time, the thread `[main]` and `INFO` are left out of each line, and so is `io.descoped.dc.` of the
class names; a line of another thread keeps its name:

```text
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
Server - Server started in 1388ms..
```

The `rawdata` content store logs twice, once for each content store component. The `Capability` line reports the
guarded memory of the secrets client, which reads the token; its list is truncated here. The authenticator is selected
after the controllers are instantiated, so a server without its token has opened its stores before it fails. A plug-in
in the plug-in folder adds one line before all of these.

`docker stop` sends the signal to `java`, the container's process, and the hook runs. The last line of the log is
`WARN Server - ShutdownHook triggered..`, and the process exits with status 143. The log lines of the shutdown after
it are often missing, because log4j2's own shutdown hook runs concurrently and stops logging.

## The configuration

`Server.configuration()` builds a `DynamicConfiguration` from six sources, a later one overriding an earlier one.
`CheckSpecifications` reads the same sources.

| Order | Source | What it reads |
|---|---|---|
| 1 | `application-defaults.properties` | Every match on the class path and module path, then the file in the working directory (the image's defaults). |
| 2 | `/conf/application-defaults.properties` | That file, when it is there. |
| 3 | `/conf/application.properties` | The file an operator writes. |
| 4 | `/conf/application-override.properties` | That file, when it is there. |
| 5 | `Configurations.environment("DC_")` | Every environment variable that starts with `DC_`, without the prefix. |
| 6 | `Configurations.systemProperties()` | Every system property. |

By itself, dynamic-configuration reads only the first match of a resource, lets the environment set only keys a file
declares, and resolves `${key}` references. `Configurations` applies dc's own rules instead: every match is read, any
source may set any key, and every value is literal, so `${` is never resolved. How an operator uses the sources is in
[Configuration](../user/configuration.md).

The configuration is read once, at server startup. Tests and an application that embeds the server build their own
with `DynamicConfiguration.builder()` and `Configurations.values(map)`.

## How the application is made

`UndertowApplication.initializeUndertowApplication(configuration)` reads the port from `data.collector.server.port`.
An overload takes the port as a parameter, where `0` binds a free port that `getPort()` reports once the server has
started. It does this, in this order:

1. It registers the JVM and process metrics, unless `data.collector.metrics.jvm.disabled` is `true`.
2. It creates the `HealthResourceFactory`, which discovers and instantiates the health sections ([Health](#health)).
3. It discovers the components, instantiates each one, calls its `initialize()`, and registers it for the next
   constructors.
4. It discovers the services and instantiates each one. A service whose `isEnabled()` is `false` is dropped.
5. It discovers the controllers and instantiates each one, keyed by its `contextPath()`.
6. It selects the authenticator, and builds the handler chain and the Undertow server on
   `data.collector.server.host` and the port.

A part that fails to instantiate aborts startup with its exception. `unwrap(Class)` returns the Undertow server, or a
component or a service by its class; tests use it to reach a service of a running server.

```mermaid
flowchart LR
    accTitle: How the application is made
    accDescr: The configuration is given to the components, then the services, then the controllers, then the authenticator, and last the Undertow server, which is not yet started.
    conf[DynamicConfiguration] --> comp[Components<br/>made and initialized]
    comp --> serv[Services<br/>made, enabled ones kept]
    serv --> ctrl[Controllers<br/>by context path]
    ctrl --> auth[Authenticator<br/>chosen and initialized]
    auth --> undertow[Undertow server<br/>not started]
```

### How the parts are found

`ServiceProviderDiscovery.discover(type)` scans the class path and the boot layer's modules that are not the JDK's
for files in `META-INF/services` named after the type. Each line is a class name. Components, services and
controllers are listed there only: `provides` cannot name them, because the module system requires a provider without
constructor arguments, and these parts take arguments. `UndertowApplication` reads the files itself. The classes of a
plug-in layer are not scanned, so a plug-in cannot add a component, a service or a controller.

The order matters for components, because a component's constructor can take only the components instantiated before
it. Within a file, the order is the line order. Controllers are keyed by their path, so their order has no effect.

| File | Classes, in order |
|---|---|
| `...spi.Component` | `BusinessSSLResourceComponent`, `ContentStoreComponent`, `RecoveryContentStoreComponent`, `HostStateComponent` |
| `...spi.Service` | `WorkerService`, `TopicDumpService`, `IntegrityCheckService`, `RecoveryService` |
| `...spi.Controller` | the six controllers of the server, and the base's `HealthController` and `MetricsController` |
| `...spi.Authenticator` | `BearerTokenAuthenticator`, in the base |

`TopicDumpService` is enabled only when `data.collector.dump.enabled` is `true`, which is why the log above has three
services.

### What a constructor is given

`InjectionParameters` registers one instance for each class. `newInstance(type)` calls the first public constructor
whose parameter types are all registered. A parameter type is matched exactly: a constructor that declares an
interface parameter does not receive the class that implements it. Each kind of part can receive what the kinds before
it created:

| Kind | Its constructor may take |
|---|---|
| Component | `DynamicConfiguration`, and the components made before it |
| Service | `DynamicConfiguration`, every component, `HealthResourceFactory` |
| Controller | `DynamicConfiguration`, every component, `HealthResourceFactory`, every enabled service |

So `TaskController(DynamicConfiguration, WorkerService)` receives the service. A controller whose constructor names a
service that is not enabled cannot be instantiated, and the server does not start.

The four interfaces are small:

| Interface | Methods | The application calls |
|---|---|---|
| `Component` | `initialize()`, `isOpen()`, `getDelegate()`, `close()` | `initialize()` once instantiated, `close()` at shutdown |
| `Service` | `isEnabled()`, `start()`, `stop()` | `start()` after the port is open, `stop()` at shutdown |
| `Controller` | `contextPath()`, `allowedMethods()`, `handleRequest(exchange)` | `handleRequest` for each request under its path |
| `Authenticator` | `name()`, `initialize(configuration)`, `authenticate(exchange)`, `challenge()` | `authenticate` for every request |

`allowedMethods()` is shown in the health section `contexts` and is not enforced: each controller validates the method
itself.

## The handler chain

Every request passes through the same handlers:

```mermaid
flowchart LR
    accTitle: The handler chain
    accDescr: A request passes CORS when it is set, then authentication, then the dispatch by its first path segment to /ping, a controller, or a 404.
    req[Request] --> cors{CORSHandler<br/>when CORS is set}
    cors -->|preflight that matches| pre[204 with the CORS headers]
    cors -->|other| authn[AuthenticationHandler]
    authn -->|refused| u401[401 with WWW-Authenticate]
    authn -->|accepted| disp[DispatchController]
    disp -->|/ping| ping[PingController, 200]
    disp -->|first segment of a controller| ctrl[The controller]
    disp -->|any other| nf[404]
```

### Routing

`DispatchController` takes the first segment of the request path and looks up the controller with that context path.
The match is exact: `/tasksx` returns 404, and `/tasks/abc` is routed to the controller of `/tasks`. `/ping` returns
200 before the controllers are consulted. A second controller with the same path silently replaces the first.
`RoutingTest` verifies this.

Each controller handles the rest of the path itself. Most compare the path and the method manually, and return 400 for
one they do not serve. `RecoveryController` uses `PathDispatcher`, which binds a path template and a method to a
callback:

```java
dispatcher = PathDispatcher.create();
dispatcher.bind("/recovery/{topic}", PUT, this::createWorker);
dispatcher.bind("/recovery", GET, this::getWorkerList);
dispatcher.bind("/recovery/{topic}", GET, this::getWorkerSummary);
dispatcher.bind("/recovery/{topic}", DELETE, this::cancelWorker);
```

`AuthenticationHandler` dispatches the exchange off Undertow's I/O thread before it calls the authenticator, so every
controller runs on a worker thread and may block. Undertow may still call a request body callback on the I/O thread
when the body had not arrived in full at the first read. `SpecificationBody.receive` dispatches again in that case,
and a new controller that reads a request body does the same.

### Authentication

Every endpoint requires authentication, including `/ping`, `/health` and `/metrics`. `UndertowApplication` loads the
`Authenticator` service providers with `ServiceLoader` and uses the one whose `name()` is
`data.collector.server.authentication.provider` (`bearer` by default). No provider with that name, or two, aborts
startup. A provider whose configuration is incomplete throws from `initialize`, so the server never runs without
authentication.

`BearerTokenAuthenticator` accepts a request whose `Authorization` header is `Bearer <token>` with the server's token.
The token is a secret, read with the secrets client; a token shorter than 32 bytes aborts startup. Only its SHA-256
digest is retained, computed in guarded memory, and a request's token is hashed and compared in constant time. A
refused request gets 401 with `WWW-Authenticate: Bearer realm="data-collector"`. The operator's side is in
[Security](../user/security.md).

### CORS

CORS is off unless `data.collector.server.cors.allow.origin` is set, to a comma-separated list of regular
expressions, each matched against the whole `Origin` header. `CORSHandler` then wraps the authentication handler, so a
preflight request is handled before authentication, as the W3C CORS model specifies. A request whose origin does not
match continues without CORS headers, and a browser rejects its response. The CORS keys are in
[Configuration](../user/configuration.md). `CORSHandlerTest` tests the handler.

### Health

`HealthResourceFactory` scans the packages under `io.descoped.dc` for classes that implement
`io.descoped.dc.api.health.HealthResource`. `WorkerService` adds one section for each running task, and moves it to
`worker-history` when the task ends. Each resource's `@HealthRenderPriority` orders the sections of `/health`:

| Priority | Section | Shown |
|---|---|---|
| 1 | `application` | always |
| 10 | `worker-<id>` | one for each running task |
| 15 | `worker-history` | always |
| 20 | `modules` | always |
| 25 | `host-limits` | always |
| 26 | `host-state-store` | always |
| 30 | `configuration` | with `?config` or `?all`; every value masked |
| 40 | `contexts` | with `?contexts` or `?all` |
| 45 | `runtime` | with `?runtime` or `?all` |
| 50 | `thread-info` | with `?threads` or `?all` |

`GET /health` returns `status` and the requested sections. `GET /health/alive` returns 200, and `GET /health/ready`
returns 200 when no section reports down, else 503. What the sections contain is in
[Running dc](../user/operations.md).

### Metrics

`MetricsController` serves `GET /metrics` in the Prometheus text format, from Prometheus's default registry, and
filters to the metrics named with `name[]` parameters. The application registers `dc_application_since`,
`dc_application_uptime` and the JVM's metrics. Core registers the engine's, named `dc_client_request_*`,
`dc_content_stream_*`, `dc_host_*`, `dc_pagination_page`, `dc_parallel_entry` and `dc_worker_*`. Each is registered
once per JVM.

## The parts of the server

The server's parts, by kind:

| Part | Kind | What it does |
|---|---|---|
| `BusinessSSLResourceComponent` | component | The certificate bundle of `data.collector.ssl-bundle.secrets.provider`, when it is set. |
| `ContentStoreComponent` | component | The content store the tasks write to, and the `TopicClaims` of checks and recoveries. |
| `RecoveryContentStoreComponent` | component | A second content store a recovery writes to, opened with `ContentStoreProvider.openBeside`. |
| `HostStateComponent` | component | The host state store, given to the host limiter the tasks share. |
| `WorkerService` | service | Runs tasks. It validates the task settings' defaults and the headers dc adds when it is constructed. |
| `AdmissionService` | service | The admissions of clients outside dc to the hosts the operator declares. |
| `TopicDumpService` | service | When enabled, writes the messages of a topic to files. |
| `IntegrityCheckService` | service | Runs integrity checks of topics, one job per topic. |
| `RecoveryService` | service | Copies a checked topic to another, one message per position. |

The controllers serve `/tasks`, `/specifications`, `/language`, `/limits`, `/admissions`, `/topics`,
`/check-integrity` and `/recovery`
([The REST API](../user/rest-api.md)).

### Tasks

`TaskController` serves `PUT /tasks`, `GET /tasks` and `DELETE /tasks/<id>`. `PUT /tasks` parses its query string
into `TaskSettings` first: `limit`, `read-ahead`, `debug` and `previous` are the task settings, and every other name is
a parameter value. An invalid one is refused with 400 before the request body is read, and the message never shows a
value.

`SpecificationBody.receive` receives the request body as UTF-8, at most `data.collector.server.max-body-bytes` (16 MiB
by default, 413 above it). `SpecificationBody.check(file, text, parameters)` parses and validates it, each step only
when the one before found no error:

1. a blank specification is the error `specification.empty`;
2. `SpecificationReader.read` parses the source text into the model ([The language in code](language.md));
3. `SpecificationCheck.of(model, parameters)` validates the model ([The engine](engine.md#the-compile)), and
   `DiagnosticPlaces` gives each diagnostic its location in the text.

A specification with an error returns 400 with the diagnostics, and the log names only their codes.

`WorkerService.createOrRejectTask(model, settings)` holds one lock for every task creation. It computes the topic
without building a worker, and refuses the task with 409 when a running task holds that topic, its page topic, or the
topic `previous` names. Otherwise it builds a `Worker` with `shareHostLimits()`, so all tasks share the limits of each
host, and `WorkManager.run` starts it on its own thread. The response is 201 with the task's path in `Location`. A
worker build failure that has diagnostics returns 400 with them; any other is a server error.

`DELETE /tasks/<id>` calls `Worker.terminate()`. An id that no running task has, a UUID or not, returns 400.

### Validation and dry run

`SpecificationController` serves `POST /specifications/validate`, which runs `SpecificationBody.check` and returns 200
with the diagnostics, and `POST /specifications/dry-run`, which calls core's `DryRun`. Neither creates a task, opens a
topic or sends a request to a source. The dry run sees none of the server's configuration except the headers dc adds
and the secret headers to mask. The Java API of the dry run is in
[Embedding dc](embedding.md#a-dry-run-of-one-page), and the endpoints' fields in
[The REST API](../user/rest-api.md).

`POST /specifications/outline` answers from the syntax tree of the parser (`SpecificationOutline`), not from the model,
so a text that is still being written, which has no model, has an outline of what could be read. The operator UI reads
a specification only through it and has no reader of the language of its own.

### The language and the limits

`LanguageController` serves `GET /language` and `GET /language/<feature>/<version>` from
`LanguageFeatures.installed()`, the built-in features and those of the plug-ins, each document written by
`FeatureDocument` ([The language in code](language.md#the-documents-written-from-the-tables)).

`LimitsController` serves `GET /limits`, `GET /limits/<host>` and `DELETE /limits/<host>`: the state of the host
limiter the tasks share, and the clearing of a block or a held budget. Its responses contain host names and numbers
only. On a shared store it reads the host's units key once with `HostStateStore.read`, which changes nothing. What
the limiter
does is in [Rate limits per host](../user/limits.md), and the endpoints' fields in
[The REST API](../user/rest-api.md).

`AdmissionController` serves `/admissions`, with which a client outside dc shares the same limiter. `AdmissionService`
reads the operator's declarations with `DeclaredHosts`, which places the lines of each `limits` value in a small
specification and validates it with `SpecificationBody.check`, so the language has one grammar and one set of checks.
The admissions are core's `ClientAdmissions` (`io.descoped.dc.core.admission`, exported to the server only). Each
request is a run of its own at the gate, so a block that ends one request's work does not end the next one's. A
standing run per server keeps the declared budgets in force between requests: a budget that comes in force starts with
a full burst, so without the standing run a client could send a burst after every idle moment. A client waits for its
permit on a virtual thread, and an admission that is never answered releases its permit after 15 minutes.

### The host state store

The host limiter persists its adaptive state for each host, and blocks, in a host state store, so they survive a
restart. `HostStateComponent` opens it before any task can run, and passes it to the limiter:

- `data.collector.limits.store` empty or `local` opens `LmdbHostStateStore`, the server's LMDB;
- any other value names a `HostStateStoreProvider`, such as `postgres`, which several instances can share;
- `data.collector.limits.egress` and `data.collector.limits.lease` set how the instances share a budget.

A store that cannot be opened, or a name that no provider or two providers have, aborts startup. A corrupt LMDB
database aborts it with a message that names `_host-limits`; the store is never recreated automatically. At shutdown
the component flushes the limiter's state and closes the store, after the tasks have ended.

`LmdbHostStateStore` is one LMDB environment in `_host-limits` under `data.collector.lmdb.directory`. It stores at
most `data.collector.limits.hosts-kept` hosts (10,000). LMDB ties a transaction to its thread, so every read and write
runs on the store's own platform thread, `dc-host-limits-store`. It passes `HostStateStoreContract`, as every host
state store does. How an operator sets up a shared store is in [Running dc](../user/operations.md).

### The plug-ins

`Plugins.load` reads the folder `data.collector.plugins.directory` names (`/opt/dc/plugins` in the image), one
subfolder for each plug-in, and passes each to the API's `PluginLoader`, which creates every plug-in's module layer
and providers before anything is installed: dc starts with every plug-in or with none. `install()` then passes the
layers to `Providers.install` and validates the language with them, which is why `Server.main` calls it before any
provider lookup. Each refusal is a `PluginException` that names the plug-in and the reason. `PluginsTest` and
`PluginServerTest` verify this. The rules a plug-in's author must know are in
[Writing a plug-in](plugins.md#plug-in-loading-in-the-server), and installing one in
[Running dc](../user/operations.md#adding-plug-ins).

### Integrity check and recovery

An integrity check reads every message of a topic and indexes its positions in the topic's own LMDB environment
under `data.collector.lmdb.directory`, then writes a summary of the duplicate positions. A recovery reads that index
and copies the topic to another, one message per position, through `RecoveryContentStoreComponent`. A job first claims
its topics in `TopicClaims`, so a check and a recovery never work on the same topic concurrently. Their use is in
[Running dc](../user/operations.md).

### The check of specification files

`CheckSpecifications` is a second main class, run in the image with `/opt/dc/check.args`. It installs the same
plug-ins as the server, runs `SpecificationBody.check` on each file, and prints one line for each diagnostic, or
`<path>: valid`. Its exit status is 0 when no file has an error, 1 when one has, 2 for a usage error and 3 when the
check itself failed. It logs to standard error only, and opens no port, topic or connection.

### The draft from an API document

`DraftSpecification` is a third main class, run with `/opt/dc/draft.args` and `just draft`. It selects the API
document reader that recognises the document by its first bytes, or the one `--reader` names, drafts with
`SpecificationDrafts.draft`, prints the specification with its notes, and validates it as the check command does a
file. The specification goes to standard output, with nothing else, the warnings and diagnostics to standard error,
and its exit status is the check's. Its use is in [Drafting from an API document](../user/drafts.md).

## Extending the server

A new endpoint is a controller, a new long-lived resource is a component, and new background work is a service.
Each is a public class in an exported package of `io.descoped.dc.server`, with one public constructor whose parameters
are the types [What a constructor is given](#what-a-constructor-is-given) allows, and one line in the file of its kind
under `data-collector-server/src/main/resources/META-INF/services/`. Nothing goes in `module-info.java`.

This controller is an example, not in the code. It serves `GET /task-count` with the number of running tasks, and
takes `WorkerService`, an enabled service:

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

It is registered with one line in `META-INF/services/io.descoped.dc.server.base.spi.Controller`:

```text
io.descoped.dc.server.task.TaskCountController
```

A test starts the test server of `data-collector-testutils` with `TestServerExtension`, as `RoutingTest` does, and
calls the endpoint with its `TestClient`, which sends the test server's token:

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

What a new part must follow:

- A context path is one segment that no other controller has, and not `/ping`.
- A controller returns 400 for a method or a path it does not serve. A request body is read with
  `SpecificationBody.receive`, or with the same care for the I/O thread.
- A response never shows a secret, a configuration value or the source text of a specification, and a log line names
  codes and classes. `PrettyJson.of` writes the JSON.
- A component that needs another lists it as a constructor parameter, and its line comes after that component's.
- A service waits for its work at shutdown with `ServerStop.await(futures, ServerStop.timeout(configuration))`.
- A configuration key it reads has the form `ConfigurationKeysTest` enforces
  ([Configuration](../user/configuration.md#the-form-of-a-key)), and gets its line in that page.
- A health section is a `HealthResource` under `io.descoped.dc` with `@HealthRenderPriority` and a constructor
  without parameters. A metric is registered once, in a static field.
- An `Authenticator` is a real service provider: `provides` in its `module-info.java`, a line in
  `META-INF/services`, a constructor without parameters and a unique `name()`.

A plug-in cannot add any of these. It contains providers of the plug-in API ([Writing a plug-in](plugins.md)).

## The image's build

The image is built from what Maven built, with the module's folder as the context. `just image` builds the regular
variant unless another is named, as `data-collector:<variant>`:

```sh
./mvnw -pl data-collector-server -am package -DskipTests
docker build --tag data-collector:debug --target debug data-collector-server
```

The regular image is the last stage, built when no target is named; `--target distroless` and `--target debug` build
the other two. `package` copies the module's runtime dependencies into `target/dependency` (execution `image-jars`,
so no test jar) beside the server's jar. Building and pushing the release images is in [Releasing](../releasing.md),
and running them in [Running dc](../user/operations.md). CI builds and tests the three on every build
([ci.yml](build.md#ciyml)).

### The stages

The `Dockerfile` has seven stages. Three bases and a stage of shared files make the three images:

```mermaid
flowchart LR
    accTitle: The stages of the image
    accDescr: The runtime stage links two Java runtimes; the app stage holds the shared files; the distroless, debug and regular images each take a base, a runtime and the app.
    bd[base-distroless] --> distroless
    bs[base-shell] --> debug
    bs --> regular
    rt[runtime<br/>Temurin 27 JDK] -->|/jre| distroless
    rt -->|/jre-debug| debug
    rt -->|/jre| regular
    rt --> app[app<br/>scratch]
    app --> distroless
    app --> debug
    app --> regular
```

| Stage | From | What it does |
|---|---|---|
| `base-distroless` | `gcr.io/distroless/base-debian13` | Debian 13 with glibc, CA certificates, time zones and OpenSSL 3, and no shell. |
| `base-shell` | `gcr.io/distroless/base-debian13:debug` | The same with busybox. |
| `runtime` | `eclipse-temurin:27...-jdk-resolute` | Splits the jars, finds the JDK modules, links the two runtimes, makes the users and folders. |
| `app` | `scratch` | What the three images share: `/opt/dc`, the users, and the folders the server writes. |
| `distroless` | `base-distroless` | `/jre` and `app`. |
| `debug` | `base-shell` | `/jre-debug` and `app`. |
| `regular` | `base-shell` | `/jre` and `app`. |

Every base is pinned by digest, so one commit always builds from the same images; Renovate updates the digests. The
bases are not `base-nossl`, because the Google and AWS secret stores need `libssl.so.3`. The native libraries of jffi
and lmdbjava need glibc.

### The runtime: the module path, jdeps and jlink

The `runtime` stage copies the jars to `/dc/lib` and runs these steps, with `pipefail`, so a failure stops the build:

1. It unpacks every jar without its `module-info.class` and runs `jdeps --print-module-deps` on the classes, since
   jdeps cannot resolve some of the jars as modules.
2. `docker/SplitModulePath.java` moves the jars that are not on the server's module path to `/dc/classpath`. The module
   path contains `io.descoped.dc.server`, every module it requires, and the providers of the services they use.
3. It adds the JDK modules the module path's descriptors require, and those a plug-in may need whether dc uses them or
   not ([the list](sdk.md#jdk-modules)). That list and the API's `PluginLoader.JDK_MODULES` are one list,
   which `RuntimeModulesTest` verifies; the test kit's `PluginCheck` holds a plug-in to it.
4. `jlink` links `/jre` with these, `jdk.charsets` and `jdk.localedata`, stripped of debug information, with a class
   data sharing archive. `java -Xshare:on --list-modules` verifies it.
5. `jlink` links `/jre-debug` with the same modules and the diagnostics modules (`jdk.jcmd`, `jdk.jfr`,
   `jdk.jdwp.agent` and more), keeping the debug information. `jcmd -h` verifies it.

The stage adds the user `dc` (10001, home `/var/lib/dc`, no login shell), and makes `/rawdata`, `/conf`, `/certs` and
`/var/lib/dc` owned by `10001:0`, so any `--user` in group 0 can run the server. Everything under `/opt/dc` is
root's, folders 755 and files 644.

The `app` stage puts in `/opt/dc` the jars (`lib`, `classpath`), `java.args`, `check.args`, `draft.args`, the empty
folder `plugins`, `log4j2-logstash.xml` and the image's defaults, `docker/application-defaults.properties`:

```properties
data.collector.plugins.directory=/opt/dc/plugins
data.collector.lmdb.directory=/var/lib/dc/lmdb
data.collector.dump.directory=/var/lib/dc/storage
```

Each image works in `/opt/dc` as user 10001, declares the volumes `/conf` and `/certs`, exposes 9990 and 9992, and
runs `java @/opt/dc/java.args`. `java` is the container's process, so the signal that stops the container reaches it.
No image enables remote access (JMX, a debugger); `JAVA_TOOL_OPTIONS` turns it on.

Not finished: the `Dockerfile`'s comment says the server reads the certificates in `/certs`. It reads a folder of
certificate bundles only when `data.collector.certs.directory` names one, which the image's defaults do not set. The
stack of `compose.yaml` mounts `local/certs` on `/certs` and sets it.

### java.args, check.args and draft.args

`docker/java.args` holds the arguments of the server's `java`:

| Argument | Why |
|---|---|
| `--enable-preview` | The engine uses structured concurrency, a preview API of JDK 27. |
| `-XX:+UseContainerSupport` | The container's limits. |
| `-XX:+StartAttachListener` | `jcmd` can attach. |
| `--enable-native-access` | `io.descoped.safe` (guarded memory) and `ALL-UNNAMED` (jffi, on the class path). |
| `--sun-misc-unsafe-memory-access` | `allow`: lmdbjava calls the memory methods of `sun.misc.Unsafe`. |
| `--add-opens`, `--add-exports` | What lmdbjava reaches in `java.base`. |
| `--add-reads` | With an `--add-opens` of core's own package: core's access to the class path. |
| `--add-modules` | `ALL-MODULE-PATH,ALL-SYSTEM`, so a plug-in can require any module of the runtime. |
| `--module-path`, `--class-path` | `/opt/dc/lib` and `/opt/dc/classpath/*`, the split of `SplitModulePath`. |
| `--module` | `io.descoped.dc.server/io.descoped.dc.server.Server`. |

`docker/check.args` has `--enable-preview`, `--enable-native-access=io.descoped.safe`, the same modules and paths, and
`CheckSpecifications` as its main class. `docker/draft.args` is the same with `DraftSpecification`. They leave out what
only the server needs. You run them with `java`, so they work in the distroless image, which has no shell:

```sh
docker run --rm --volume "$PWD/spec.dc:/spec.dc:ro" \
    --entrypoint java data-collector @/opt/dc/check.args /spec.dc
docker run --rm --volume "$PWD/metadata.xml:/document:ro" \
    --entrypoint java data-collector @/opt/dc/draft.args /document \
    --resource /users --id USERS
```

The flags a JVM needs to run dc outside the image are in
[Embedding dc](embedding.md#modules-and-jvm-flags).

### On a developer's machine

`just dev` runs the server without Docker. It builds as `just build` does, splits the jars with `SplitModulePath`, and
starts `Server` with the arguments of `docker/java.args` and this build's paths, without `-XX:+UseContainerSupport`.
It passes the server the stack's token, `data-collector-server/local/secrets/bearer-token`, which `just token`
creates the first time.

`just up` starts the stack of `compose.yaml`: the image built from this checkout, run as this machine's user in group
0, its ports on 127.0.0.1 only, and the token as a compose secret. `just check <files>` and `just draft <file>` run the
image's check and draft commands on files of the checkout ([Running dc](../user/operations.md#the-stack)).

## Tests

The tests of `data-collector-server-base` are in its module: authentication, CORS, metrics, health, the path
dispatcher and `ServiceProviderDiscoveryTest`. The tests of `data-collector-server` start the test server of
`data-collector-testutils`, the same `UndertowApplication` with the server's parts on a free port and a test
authenticator ([The build](build.md#the-embedded-test-servers)). Some of them, by package:

| Package | Tests |
|---|---|
| `server` | `RoutingTest`, `CheckSpecificationsTest`, `DraftSpecificationTest`, `ConfigurationKeysTest`, `DockerServerTest` |
| `task` | `TaskControllerTest`, `TaskSettingsTest`, `WorkerServiceTest`, `WorkManagerTest`, `SharedTopicPinsTest` |
| `specification` | `SpecificationAnswerTest`, `DryRunEndpointTest`, `BodyLimitTest`, `DiagnosticPlacesTest` |
| `language` | `LanguageControllerTest`, `DcFeaturesTest` |
| `limits` | `LimitsControllerTest`, `AdmissionEndpointTest`, `DeclaredHostsTest`, `LimitsSharesTest`, `LmdbHostStateStoreContractTest`, `HostStateRestartTest` |
| `plugins` | `PluginsTest`, `PluginServerTest`, `RuntimeModulesTest` |
| `content` | `CrashResumeTest`, `StopDuringPublishTest`, `TopicClaimsTest`, `TopicDumpServiceTest` |
| `integrity`, `recovery` | `IntegrityCheckTest`, `IntegrityCheckServiceTest`, `RecoveryTest`, `RecoveryServiceTest` |

The module's Surefire `argLine` adds what the tests need beyond the server's arguments: the access lmdbjava needs,
`java.net.http` for the test client, and the compiler's modules for the tests that build plug-in jars.

## Rules to keep

The rules every change follows are in [the architecture](architecture.md#invariants). Three of them
concern only the server: configuration through `Configurations`, plug-ins first and all or none, and a read-only
`/opt/dc`.
