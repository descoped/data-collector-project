---
title: "The server"
description: "The Undertow application, the parts of the server, how to add one, and how the server's image is built."
order: 9
---

# The server

This page explains the code of the two modules that make dc a server, `data-collector-server-base` and
`data-collector-server`, and how its image is built. It is for developers who change or extend the server. The
endpoints as an operator calls them are in [The REST API](../user/rest-api.md), the image as an operator runs it in
[Running dc](../user/operations.md), and every key in [Configuration](../user/configuration.md).

## What the two modules are for

`data-collector-server-base` (`io.descoped.dc.server.base`) is an Undertow application that knows nothing of
specifications. It gives:

- the configuration sources of dc, `Configurations`;
- the application, `UndertowApplication`, which makes the parts it finds and holds them until it stops;
- the four kinds of part, in `io.descoped.dc.server.base.spi`: `Component`, `Service`, `Controller` and
  `Authenticator`, with `HttpMethod`;
- the handlers in front of every controller: CORS, authentication and the dispatch by path;
- the endpoints every server has: `/ping`, `/health` and `/metrics`, and the bearer token authenticator.

`data-collector-server` (`io.descoped.dc.server`) adds what dc does over HTTP: tasks, the check and dry run of a
specification, the language, the host limiter's state, integrity checks and recovery. It requires core, the DSL, the
DSL model and the application. Its runtime dependencies put every plug-in of `plugins/` on the module path, with the
providers of rawdata-client and of the secrets client. None of them is `requires`d: the API modules declare `uses`. A
plug-in that no setting or specification names does nothing.

## Where things are

The base's classes, in `data-collector-server-base/src/main/java/io/descoped/dc/server/base/`:

| Class or package | What it holds |
|---|---|
| `UndertowApplication` | Makes the parts, the handler chain and the Undertow server; starts and stops them. |
| `Configurations` | The configuration sources: properties files, environment variables, system properties, fixed values. |
| `ServiceProviderDiscovery` | Finds the classes named in `META-INF/services` files, with ClassGraph. |
| `InjectionParameters` | What a constructor may be given, and the making of an instance with it. |
| `spi/` | `Component`, `Service`, `Controller`, `Authenticator`, `HttpMethod`. |
| `controller/` | `DispatchController`, `PingController`, `HealthController`, `MetricsController`, `CORSHandler`, `PathDispatcher`. |
| `security/` | `AuthenticationHandler`, `BearerTokenAuthenticator`. |
| `health/`, `metrics/` | The health sections and the gauges of the application. |

The server's packages, in `data-collector-server/src/main/java/io/descoped/dc/server/`:

| Class or package | What it holds |
|---|---|
| `Server` | The main class. |
| `CheckSpecifications` | The image's second command, the check of specification files. |
| `DraftSpecification` | The image's third command, the draft from an API document. |
| `ServerStop`, `PrettyJson` | How long a service waits for its work at a stop; the JSON of the answers. |
| `task/` | `TaskController`, `TaskSettings`, `WorkerService`, `WorkManager`. |
| `specification/` | `SpecificationController`, `SpecificationBody`, `DryRunBody`, `DiagnosticPlaces`. |
| `language/`, `limits/` | `LanguageController`; `LimitsController`, `HostStateComponent`, `LmdbHostStateStore`. |
| `plugins/` | `Plugins`, the folder of plug-ins. The one package the module does not export. |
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
3. It loads and installs the plug-ins of the folder of plug-ins ([The plug-ins](#the-plug-ins)), before anything
   looks a provider up. A plug-in that cannot be installed stops the start.
4. It calls `UndertowApplication.initializeUndertowApplication(configuration)`, which makes every part
   ([How the application is made](#how-the-application-is-made)). It opens no port.
5. It adds a shutdown hook, which calls `application.stop()`.
6. It calls `application.start()`. Undertow opens the port, and each service starts in the order it was found.
7. The main thread joins itself, so it waits until it is interrupted. A `finally` calls `application.stop()`.

`UndertowApplication.stop()` stops Undertow, stops each service in the order it was found, and closes each component
in the order it was made. Each service waits for its work: `WorkerService` asks every running task to end, and the
integrity check and recovery wait for their jobs. Each waits at most `data.collector.worker.stop-timeout` (`PT30S`
when it is not set). The content stores and the store of host state are components, so they close after the work
that writes to them has ended.

Not finished: a component whose `close()` throws stops the stop, so the components after it are not closed.
`stop()` has no guard against a second call, and `Server.main` calls it from the shutdown hook and from its
`finally` when the start fails.

This is the start of the image, with the bearer token given as a file through the secrets provider `mounted`, from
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

The `rawdata` content store logs twice, once for each content store component. The line of `Capability` is the
guarded memory of the secrets client, which reads the token; its list is cut short here. The authenticator is chosen
after the controllers are made, so a server without its token has opened its stores before it fails. A plug-in in the
folder of plug-ins adds one line before all of these.

`docker stop` sends the signal to `java`, the container's process, and the hook runs. The last line of the log is
`WARN Server - ShutdownHook triggered..`, and the process ends with 143. The lines of the stop after it are often
missing, because log4j2's own shutdown hook runs at the same time and stops the logging.

## The configuration

`Server.configuration()` builds a `DynamicConfiguration` from six sources, a later one winning over an earlier one.
`CheckSpecifications` reads the same sources.

| Order | Source | What it reads |
|---|---|---|
| 1 | `application-defaults.properties` | Every match on the class path and module path, then the file in the working directory (the image's defaults). |
| 2 | `/conf/application-defaults.properties` | That file, when it is there. |
| 3 | `/conf/application.properties` | The file an operator writes. |
| 4 | `/conf/application-override.properties` | That file, when it is there. |
| 5 | `Configurations.environment("DC_")` | Every environment variable that starts with `DC_`, without the prefix. |
| 6 | `Configurations.systemProperties()` | Every system property. |

dynamic-configuration by itself reads only the first match of a resource, lets the environment set only keys a file
declares, and resolves `${key}` references. `Configurations` keeps dc's own rules instead: every match is read, any
source may set any key, and every value is literal, so `${` is never resolved. How an operator uses the sources is in
[Configuration](../user/configuration.md).

The configuration is read once, when the server starts. Tests and an application that embeds the server build their
own with `DynamicConfiguration.builder()` and `Configurations.values(map)`.

## How the application is made

`UndertowApplication.initializeUndertowApplication(configuration)` reads the port from `data.collector.server.port`.
An overload takes the port itself, where `0` gives a free port that `getPort()` reports once the server has started.
It does this, in this order:

1. It registers the JVM and process metrics, unless `data.collector.metrics.jvm.disabled` is `true`.
2. It makes the `HealthResourceFactory`, which finds and makes the health sections ([Health](#health)).
3. It finds the components, makes each one, calls its `initialize()`, and registers it for the next constructors.
4. It finds the services and makes each one. A service whose `isEnabled()` is `false` is dropped.
5. It finds the controllers and makes each one, keyed by its `contextPath()`.
6. It chooses the authenticator, and builds the handler chain and the Undertow server on
   `data.collector.server.host` and the port.

A part that fails to be made stops the start with its exception. `unwrap(Class)` gives the Undertow server, a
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

The order matters for components, because a component can be given only the components made before it. Within a file
the order is that of its lines. Controllers are kept by their path, so their order changes nothing.

| File | Classes, in order |
|---|---|
| `...spi.Component` | `BusinessSSLResourceComponent`, `ContentStoreComponent`, `RecoveryContentStoreComponent`, `HostStateComponent` |
| `...spi.Service` | `WorkerService`, `TopicDumpService`, `IntegrityCheckService`, `RecoveryService` |
| `...spi.Controller` | the six controllers of the server, and the base's `HealthController` and `MetricsController` |
| `...spi.Authenticator` | `BearerTokenAuthenticator`, in the base |

`TopicDumpService` is enabled only when `data.collector.dump.enabled` is `true`, which is why the log above has three
services.

### What a constructor is given

`InjectionParameters` holds one instance for each class. `newInstance(type)` calls the first public constructor whose
every parameter type is registered. A parameter type is matched exactly: a constructor that asks for an interface is
not given the class that implements it. Each kind of part is given what the kinds before it made:

| Kind | Its constructor may take |
|---|---|
| Component | `DynamicConfiguration`, and the components made before it |
| Service | `DynamicConfiguration`, every component, `HealthResourceFactory` |
| Controller | `DynamicConfiguration`, every component, `HealthResourceFactory`, every enabled service |

So `TaskController(DynamicConfiguration, WorkerService)` gets the service. A controller whose constructor names a
service that is not enabled cannot be made, and the server does not start.

The four interfaces are small:

| Interface | Methods | The application calls |
|---|---|---|
| `Component` | `initialize()`, `isOpen()`, `getDelegate()`, `close()` | `initialize()` once made, `close()` at the stop |
| `Service` | `isEnabled()`, `start()`, `stop()` | `start()` after the port is open, `stop()` at the stop |
| `Controller` | `contextPath()`, `allowedMethods()`, `handleRequest(exchange)` | `handleRequest` for each request under its path |
| `Authenticator` | `name()`, `initialize(configuration)`, `authenticate(exchange)`, `challenge()` | `authenticate` for every request |

`allowedMethods()` is shown in the health section `contexts` and is not enforced: each controller checks the method
itself.

## The handler chain

Every request passes the same handlers:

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

`DispatchController` takes the first segment of the request path and looks it up in the controllers by their context
path. The match is exact: `/tasksx` is 404, and `/tasks/abc` goes to the controller of `/tasks`. `/ping` is answered
with 200 before the controllers are looked at. A second controller with the same path replaces the first without a
word. `RoutingTest` holds this.

What a controller does with the rest of the path is its own. Most compare the path and the method by hand, and answer
400 for one they do not serve. `RecoveryController` uses `PathDispatcher`, which binds a path template and a method to
a callback:

```java
dispatcher = PathDispatcher.create();
dispatcher.bind("/recovery/{topic}", PUT, this::createWorker);
dispatcher.bind("/recovery", GET, this::getWorkerList);
dispatcher.bind("/recovery/{topic}", GET, this::getWorkerSummary);
dispatcher.bind("/recovery/{topic}", DELETE, this::cancelWorker);
```

`AuthenticationHandler` moves the exchange off Undertow's I/O thread before it calls the authenticator, so every
controller runs on a worker thread and may block. Undertow may still call a body's callback on the I/O thread when the
body was not all there at the first read. `SpecificationBody.receive` dispatches again in that case, and a new
controller that reads a body does the same.

### Authentication

Every endpoint requires authentication, `/ping`, `/health` and `/metrics` among them. `UndertowApplication` loads the
providers of `Authenticator` with `ServiceLoader` and uses the one whose `name()` is
`data.collector.server.authentication.provider` (`bearer` by default). No provider of that name, or two, stops the
start. A provider whose configuration is incomplete throws from `initialize`, so the server never runs without
authentication.

`BearerTokenAuthenticator` accepts a request whose `Authorization` header is `Bearer <token>` with the server's token.
The token is a secret, read with the secrets client; a token shorter than 32 bytes stops the start. Only its SHA-256
digest is kept, made in guarded memory, and a request's token is hashed and compared in constant time. A refused
request gets 401 with `WWW-Authenticate: Bearer realm="data-collector"`. The operator's side is in
[Security](../user/security.md).

### CORS

CORS is off unless `data.collector.server.cors.allow.origin` is set, to a comma-separated list of regular
expressions, each matched against the whole `Origin` header. `CORSHandler` then wraps the authentication handler, so a
preflight is answered before authentication, as the W3C CORS model says. A request whose origin does not match goes on
without CORS headers, and a browser refuses its answer. The keys of CORS are in
[Configuration](../user/configuration.md). `CORSHandlerTest` holds the handler.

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

`GET /health` answers with `status` and the sections asked for. `GET /health/alive` is 200, and `GET /health/ready` is
200 when no section says it is down, else 503. What the sections hold is in [Running dc](../user/operations.md).

### Metrics

`MetricsController` serves `GET /metrics` in the Prometheus text format, from Prometheus's default registry, and only
the named metrics with `name[]` parameters. The application registers `dc_application_since`, `dc_application_uptime`
and the JVM's metrics. Core registers the engine's, named `dc_client_request_*`, `dc_content_stream_*`, `dc_host_*`,
`dc_pagination_page`, `dc_parallel_entry` and `dc_worker_*`. Each is registered once in a JVM.

## The parts of the server

The server's parts, by kind:

| Part | Kind | What it does |
|---|---|---|
| `BusinessSSLResourceComponent` | component | The certificate bundle of `data.collector.ssl-bundle.secrets.provider`, when it is set. |
| `ContentStoreComponent` | component | The content store the tasks write to, and the `TopicClaims` of checks and recoveries. |
| `RecoveryContentStoreComponent` | component | A second content store a recovery writes to, opened with `ContentStoreProvider.openBeside`. |
| `HostStateComponent` | component | The store of host state, given to the host limiter the tasks share. |
| `WorkerService` | service | Runs tasks. It checks the task settings' defaults and the headers dc adds when it is made. |
| `TopicDumpService` | service | When enabled, writes the messages of a topic to files. |
| `IntegrityCheckService` | service | Runs integrity checks of topics, one job per topic. |
| `RecoveryService` | service | Copies a checked topic to another, one message per position. |

The six controllers serve `/tasks`, `/specifications`, `/language`, `/limits`, `/check-integrity` and `/recovery`
([The REST API](../user/rest-api.md)).

### Tasks

`TaskController` serves `PUT /tasks`, `GET /tasks` and `DELETE /tasks/<id>`. `PUT /tasks` reads its query into
`TaskSettings` first: `limit`, `read-ahead`, `debug` and `previous` are the task settings, and every other name is a
value of a parameter. A wrong one is refused with 400 before the body is read, and the message never shows a value.

The body is received with `SpecificationBody.receive`, at most `data.collector.server.max-body-bytes` (16 MiB by
default, 413 above it), as UTF-8. `SpecificationBody.check(file, text, parameters)` reads and checks it, each step only
when the one before found no error:

1. a blank text is the error `specification.empty`;
2. `SpecificationReader.read` reads the text into the model ([The language in code](language.md));
3. `SpecificationCheck.of(model, parameters)` checks the model ([The engine](engine.md#the-compile)), and
   `DiagnosticPlaces` gives each diagnostic its place in the text.

A text with an error is answered 400 with the diagnostics, and the log names only their codes.

`WorkerService.createOrRejectTask(model, settings)` holds one lock for every creation. It works out the topic without
building a worker, and refuses the task with 409 when a running task holds that topic, its page topic, or the topic
`previous` names. Otherwise it builds a `Worker` with `shareHostLimits()`, so every task meets a host together with
the others, and `WorkManager.run` starts it on a thread of its own. The answer is 201. A failure while the worker is
built that has diagnostics is 400 with them; any other is the server's.

`DELETE /tasks/<id>` calls `Worker.terminate()`. Not finished: an id that is not a UUID answers 500, because
`WorkerService.cancelTask` calls `UUID.fromString` and its exception reaches Undertow.

### Validation and dry run

`SpecificationController` serves `POST /specifications/validate`, which runs `SpecificationBody.check` and answers 200
with the diagnostics, and `POST /specifications/dry-run`, which calls core's `DryRun`. Neither creates a task, opens a
topic or sends a request to a source. The dry run sees none of the server's configuration but the headers dc adds and
the secret headers to mask. The Java API of the dry run is in
[Embedding dc](embedding.md#a-dry-run-of-one-page), and the endpoints' fields in
[The REST API](../user/rest-api.md).

### The language and the limits

`LanguageController` serves `GET /language` and `GET /language/<feature>/<version>` from
`LanguageFeatures.installed()`, the built-in features and those of the plug-ins, each document written by
`FeatureDocument` ([The language in code](language.md#the-documents-written-from-the-tables)).

`LimitsController` serves `GET /limits`, `GET /limits/<host>` and `DELETE /limits/<host>`: the state of the host
limiter the tasks share, and the end of a block or a held budget. Its answers hold host names and numbers only. On a
shared store it reads the host's units key once with `HostStateStore.read`, which changes nothing. What the limiter
does is in [Being gentle with hosts](../user/limits.md), and the endpoints' fields in
[The REST API](../user/rest-api.md).

### The store of host state

The host limiter keeps what it learned of a host, and a block, in a store of host state, so they outlive a restart.
`HostStateComponent` opens it before any task can run, and gives it to the limiter:

- `data.collector.limits.store` empty or `local` opens `LmdbHostStateStore`, the server's LMDB;
- any other value names a `HostStateStoreProvider`, such as `postgres`, which several instances can share;
- `data.collector.limits.egress` and `data.collector.limits.lease` set how the instances share a budget.

A store that cannot be opened, or a name that no provider or two providers give, stops the start. A damaged LMDB
database stops it with a message that names `_host-limits`; the store is never made anew by itself. At the stop the
component writes what the limiter learned and closes the store, after the tasks have ended.

`LmdbHostStateStore` is one LMDB environment in `_host-limits` under `data.collector.lmdb.directory`. It keeps at most
`data.collector.limits.hosts-kept` hosts (10,000). LMDB ties a transaction to its thread, so every read and write runs
on one platform thread of the store's own, `dc-host-limits-store`. It passes `HostStateStoreContract`, as every store
of host state does. How an operator sets up a shared store is in [Running dc](../user/operations.md).

### The plug-ins

`Plugins.load` reads the folder `data.collector.plugins.directory` names (`/opt/dc/plugins` in the image), one
subfolder for each plug-in, and hands each to the API's `PluginLoader`, which makes every plug-in's module layer and
providers before anything is installed: dc starts with every plug-in or with none. `install()` then hands the layers
to `Providers.install` and checks the language with them, which is why `Server.main` calls it before anything looks a
provider up. Each refusal is a `PluginException` that names the plug-in and the reason. `PluginsTest` and
`PluginServerTest` hold this. The rules a plug-in's author must know are in
[Writing a plug-in](plugins.md#loaded-as-the-server-loads-it), and installing one in
[Running dc](../user/operations.md#adding-plug-ins).

### Integrity check and recovery

An integrity check reads every message of a topic and indexes its positions in an LMDB environment of the topic's own
under `data.collector.lmdb.directory`, then writes a summary of the duplicate positions. A recovery reads that index
and copies the topic to another, one message per position, through `RecoveryContentStoreComponent`. A job claims its
topics in `TopicClaims` first, so a check and a recovery never work on one topic at once. Their use is in
[Running dc](../user/operations.md).

### The check of specification files

`CheckSpecifications` is a second main class, run in the image with `/opt/dc/check.args`. It installs the plug-ins
the server would, runs `SpecificationBody.check` on each file, and prints one line for each diagnostic, or
`<path>: valid`. Its exit status is 0 when no file has an error, 1 when one has, 2 for a wrong call and 3 when the
check itself failed. It logs to standard error only, and opens no port, topic or connection.

### The draft from an API document

`DraftSpecification` is a third main class, run with `/opt/dc/draft.args` and `just draft`. It chooses the reader of
API documents that knows the document by its first bytes, or the one `--reader` names, drafts with
`SpecificationDrafts.draft`, prints the text with its notes, and checks it as the check of a file does. The text goes
to standard output alone, the warnings and diagnostics to standard error, and its exit status is the check's. Its use
is in [Drafting from an API document](../user/drafts.md).

## Extending the server

A new endpoint is a controller, a new long-lived resource is a component, and new background work is a service.
Each is a public class in an exported package of `io.descoped.dc.server`, with one public constructor whose parameters
are the types [What a constructor is given](#what-a-constructor-is-given) allows, and one line in the file of its kind
under `data-collector-server/src/main/resources/META-INF/services/`. Nothing goes in `module-info.java`.

This controller is an example, not in the code. It answers `GET /task-count` with the number of running tasks, and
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

What a new part keeps:

- A context path is one segment that no other controller has, and not `/ping`.
- A controller answers a method or a path it does not serve with 400. A body is read with
  `SpecificationBody.receive`, or with the same care for the I/O thread.
- An answer never shows a secret, a configuration value or the text of a specification, and a log line names codes
  and classes. `PrettyJson.of` writes the JSON.
- A component that needs another lists it as a constructor parameter, and its line comes after that component's.
- A service waits for its work at its stop with `ServerStop.await(futures, ServerStop.timeout(configuration))`.
- A configuration key it reads has the form `ConfigurationKeysTest` holds
  ([Configuration](../user/configuration.md#the-form-of-a-key)), and gets its line in that page.
- A health section is a `HealthResource` under `io.descoped.dc` with `@HealthRenderPriority` and a constructor
  without parameters. A metric is registered once, in a static field.
- An `Authenticator` is a real service provider: `provides` in its `module-info.java`, a line in
  `META-INF/services`, a constructor without parameters and a unique `name()`.

A plug-in cannot add any of these. It gives providers of the plug-in API ([Writing a plug-in](plugins.md)).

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
and running them in [Running dc](../user/operations.md). CI builds and checks the three on every build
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

Every base is named by its digest, so one commit always builds from the same images; Renovate moves the digests. The
bases are not `base-nossl`, because the Google and AWS secret stores need `libssl.so.3`. glibc is needed by the native
libraries of jffi and lmdbjava.

### The runtime: the module path, jdeps and jlink

The `runtime` stage copies the jars to `/dc/lib` and runs these steps, with `pipefail`, so a failure stops the build:

1. It unpacks every jar without its `module-info.class` and runs `jdeps --print-module-deps` on the classes, since
   jdeps cannot resolve some of the jars as modules.
2. `docker/SplitModulePath.java` moves the jars that are not on the server's module path to `/dc/classpath`. The module
   path holds `io.descoped.dc.server`, every module it requires, and the providers of the services they use.
3. It adds the JDK modules the module path's descriptors require, and those a plug-in may need whether dc uses them or
   not ([the list](sdk.md#the-modules-of-the-jdk)). That list and the API's `PluginLoader.JDK_MODULES` are one list,
   which `RuntimeModulesTest` holds; the test kit's `PluginCheck` holds a plug-in to it.
4. `jlink` links `/jre` with these, `jdk.charsets` and `jdk.localedata`, stripped of debug information, with a class
   data sharing archive. `java -Xshare:on --list-modules` checks it.
5. `jlink` links `/jre-debug` with the same modules and those of diagnostics (`jdk.jcmd`, `jdk.jfr`, `jdk.jdwp.agent`
   and more), keeping the debug information. `jcmd -h` checks it.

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
No remote access (JMX, a debugger) is on in any image; `JAVA_TOOL_OPTIONS` turns it on.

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
only the server needs. They are called with `java`, so they work in the distroless image, which has no shell:

```sh
docker run --rm --volume "$PWD/spec.dc:/spec.dc:ro" \
    --entrypoint java data-collector @/opt/dc/check.args /spec.dc
docker run --rm --volume "$PWD/metadata.xml:/document:ro" \
    --entrypoint java data-collector @/opt/dc/draft.args /document \
    --resource /users --id USERS
```

The flags a JVM needs to run dc outside the image are in
[Embedding dc](embedding.md#the-module-and-the-flags-of-the-jvm).

### On a developer's machine

`just dev` runs the server without Docker. It builds as `just build` does, splits the jars with `SplitModulePath`, and
starts `Server` with the arguments of `docker/java.args` and this build's paths, without `-XX:+UseContainerSupport`.
It gives the server the token of the stack, `data-collector-server/local/secrets/bearer-token`, which `just token`
makes the first time.

`just up` starts the stack of `compose.yaml`: the image built from this checkout, run as this machine's user in group
0, its ports on 127.0.0.1 only, and the token as a compose secret. `just check <files>` and `just draft <file>` run the
image's check and draft commands on files of the checkout ([Running dc](../user/operations.md#the-stack)).

## Tests

The tests of `data-collector-server-base` are in its module: authentication, CORS, metrics, health, the path
dispatcher and `ServiceProviderDiscoveryTest`. The tests of `data-collector-server` start the test server of
`data-collector-testutils`, the same `UndertowApplication` with the server's parts on a free port and a test
authenticator ([The build](build.md#the-embedded-test-servers)). Among them, by package:

| Package | Tests |
|---|---|
| `server` | `RoutingTest`, `CheckSpecificationsTest`, `DraftSpecificationTest`, `ConfigurationKeysTest`, `DockerServerTest` |
| `task` | `TaskControllerTest`, `TaskSettingsTest`, `WorkerServiceTest`, `WorkManagerTest`, `SharedTopicPinsTest` |
| `specification` | `SpecificationAnswerTest`, `DryRunEndpointTest`, `BodyLimitTest`, `DiagnosticPlacesTest` |
| `language` | `LanguageControllerTest`, `DcFeaturesTest` |
| `limits` | `LimitsControllerTest`, `LimitsSharesTest`, `LmdbHostStateStoreContractTest`, `HostStateRestartTest` |
| `plugins` | `PluginsTest`, `PluginServerTest`, `RuntimeModulesTest` |
| `content` | `CrashResumeTest`, `StopDuringPublishTest`, `TopicClaimsTest`, `TopicDumpServiceTest` |
| `integrity`, `recovery` | `IntegrityCheckTest`, `IntegrityCheckServiceTest`, `RecoveryTest`, `RecoveryServiceTest` |

The module's Surefire `argLine` adds what the tests need beyond the server's arguments: what lmdbjava reaches,
`java.net.http` for the test client, and the compiler's modules for the tests that build plug-in jars.

## Rules to keep

The rules every change keeps are in [the architecture](architecture.md#the-rules-a-change-keeps). Three of them
concern the server alone: configuration through `Configurations`, plug-ins first and all or none, and `/opt/dc`
read-only.
