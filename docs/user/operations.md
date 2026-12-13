---
title: "Running dc"
description: >-
  The image, the stack, plug-ins, browsers, the store of host state, health, metrics, logs, a topic as files, checks
  and the draft command.
order: 10
section: Operate
---

# Running Data Collector

This document is about running Data Collector (dc): the parts of a running dc, the container image and what is where
in it, the stack of the repository and the compose setups of `examples/`, starting and stopping, the plug-ins the
image ships and adding others, the browsers that crawls and journeys use, the store of host state, health, metrics,
logs, the integrity check and recovery, and the image's two commands that run no server: the check of a specification
file and the draft from an API document. It is for people who run dc, for themselves or for others. The configuration
keys it names are described in [Configuration](configuration.md), and what dc protects and how in
[Security](security.md).

## About what is shown

- The commands were run against the debug image built from the repository, tagged here `data-collector:dev`, on a
  port of its own and with a container name of its own. The addresses are written with the default port, 9990, and the
  container is called `dc`; nothing else differs.
- A line of the log is shown with its time, its thread, its level, its logger and its message, as the image's log
  configuration writes it. A line longer than this page allows is broken here, and the rest is indented.
- An answer of the server is shown with its status line, the headers that matter and its body.
- The runs with a shared store of host state used PostgreSQL 18.
- The tasks of the runs used the specification `collectors/brreg/specs/enhetsregisteret-test-spec.dc`, which reads the
  public API of Enhetsregisteret, with a small `limit`.

## The parts of a running dc

dc is one process, the server. It takes [specifications](../glossary.md#specification) over HTTP and runs each as a
[task](../glossary.md#task), which writes what it collects to a [topic](../glossary.md#topic). Around the server are
the parts the configuration chooses:

| Part | What it is | Where it is |
|---|---|---|
| The [content store](../glossary.md#content-store) | Where the topics are written. | In the image: `rawdata`, the default, which writes through a provider of its own to memory, files, PostgreSQL, Google Cloud Storage or Amazon S3; and `discarding`, which drops the content. |
| The [store of host state](../glossary.md#store-of-host-state) | What the [host limiter](../glossary.md#host-limiter) learned of each host, a [block](../glossary.md#block) in force, and what was spent of each budget of a host. | `local`, a database in the server's data directory, by default; `postgres`, for several instances. |
| The integrity check indexes | One index of each topic that was checked. | The server's data directory. |
| A secret store | Where the server's bearer token, the content encryption keys, certificate bundles, the password of the store of host state `postgres` and the secrets of specifications are read. | Mounted files, Google Secret Manager or AWS Secrets Manager; a local file for development. |
| The browsers | [Lightpanda](../glossary.md#lightpanda), which renders pages for the fetcher `browser`; Chromium behind an [egress proxy](../glossary.md#egress-proxy), for [journeys](../glossary.md#journey). | Containers of their own, never in dc's image. |
| [Plug-ins](../glossary.md#plug-in) | Query languages, functions, signers, fetchers, connectors, content stores, stores of host state and readers of API documents. | Those of this repository in the image, beside dc's own jars. Those of others in a folder of the image, `/opt/dc/plugins`. |

```mermaid
flowchart LR
    client[Client] -->|HTTP with the bearer token| dc[dc server]
    dc -->|requests| sources[Sources]
    dc -->|DevTools protocol| lightpanda[Lightpanda]
    dc -->|DevTools protocol| chromium[Chromium]
    chromium --> proxy[Egress proxy] --> sites[Sites of journeys]
    lightpanda --> sources
    dc --> content[(Content store)]
    dc --> hoststate[(Store of host state)]
    dc --> secrets[(Secret store)]
    prometheus[Prometheus] -->|/metrics| dc
```

As it comes, the server keeps its topics in memory (`rawdata.client.provider=memory`), and they are gone when it
stops. That is for trying dc. [Configuration](configuration.md) has the keys that choose a content store that keeps
them.

## The image

dc is built as an image in three variants of the same server. Each is for Linux on amd64 and arm64; a build on one
machine makes the image of its own architecture.

| Variant | Target of the build | What it is for |
|---|---|---|
| regular | `regular`, the default | It has a shell and the small tools of busybox (`sh`, `ls`, `ps`, `wget`, `top`, `vi`), for looking around in a running container. |
| distroless | `distroless` | No shell and no program but `java`. For production, and for platforms where no shell is used. |
| debug | `debug` | The regular image with the tools of the JDK for diagnostics: `jcmd`, `jstack`, `jmap`, `jstat`, `jhsdb`, JFR, heap dumps, remote JMX and a remote debugger. See [Diagnostics with the debug image](#diagnostics-with-the-debug-image). |

The image is made from what Maven has built. From the root of the repository:

```sh
./mvnw -pl data-collector-server -am clean package -DskipTests
docker build -t data-collector data-collector-server
docker build -t data-collector:distroless --target distroless data-collector-server
docker build -t data-collector:debug --target debug data-collector-server
```

`just image` does the Maven build and builds the regular image as `data-collector:regular` (`just image debug`,
`just image distroless` the others). [The stack](#the-stack) builds its own, `data-collector:dev`.

A release publishes the three variants on Docker Hub as `descoped/data-collector`, each for amd64 and arm64, with an
SBOM and the provenance of its build, and signed with cosign ([Releasing](../releasing.md)). dc is not released yet,
and until then you build the image yourself, as above.

| Tags | Variant |
|---|---|
| `X.Y.Z`, `X.Y`, `X`, `latest` | regular |
| `X.Y.Z-distroless`, `X.Y-distroless`, `X-distroless`, `distroless` | distroless |
| `X.Y.Z-debug`, `X.Y-debug`, `X-debug`, `debug` | debug |

The tags `X.Y`, `X` and `latest` move to every release. Each image is signed by its digest, keylessly, by the
identity of the release workflow on GitHub, so every tag of it carries the signature. To check one:

```sh
identity='^https://github.com/descoped/data-collector-project/.github/workflows/release.yml@refs/heads/master$'
cosign verify descoped/data-collector:X.Y.Z --certificate-identity-regexp "$identity" \
  --certificate-oidc-issuer https://token.actions.githubusercontent.com
```

What is in each image:

- A Java runtime of Temurin 27, linked with only the parts of Java that dc and its plug-ins may use, in `/opt/java`.
  The debug image has the parts for diagnostics as well.
- The C library glibc, OpenSSL 3, CA certificates and time zones, from Google's distroless images of Debian 13, and
  in the regular and the debug image busybox in `/busybox`. No package manager. Every image the build starts from is
  named by its digest.
- dc in `/opt/dc` with every plug-in of the repository, each a jar beside dc's own in `/opt/dc/lib`:
  - the content store `rawdata`, with its providers `memory`, `filesystem`, `postgres`, `gcs` and `s3`, and the
    content store `discarding`;
  - the query language `css`;
  - the fetcher `browser`, which drives Lightpanda and Chromium ([The browsers](#the-browsers));
  - the connector `sharepoint 1` ([Connectors](connectors.md));
  - the store of host state `postgres` ([Several instances](#several-instances-postgres));
  - the OData and OpenAPI readers of API documents (`odata`, `openapi`), which the draft command uses
    ([Drafting from an API document](#drafting-from-an-api-document)).
- The secret store providers `mounted`, `safe-configuration`, `google-secret-manager` and `aws-secrets-manager`.
- No script. `java` is the process of the container, so the signal that stops the container reaches it.

The plug-ins the image ships are used only where they are chosen. `rawdata` is the content store unless
`data.collector.content.store` names another, and the store of host state is `local` unless
`data.collector.limits.store` names another. A query language, the fetcher and the connector are used by the
specifications whose `uses` line names them, and a reader of API documents only by the draft command. `GET /language`
lists the features of the language the server has, those of every plug-in among them
([Adding plug-ins](#adding-plug-ins) shows it).

### What is where

| Path | What it holds | Who can write it |
|---|---|---|
| `/opt/dc` | The working directory: the jars (`lib`, the modules of dc, of its plug-ins and of the libraries that are modules; `classpath`, the libraries that are not), the arguments of `java` for the server (`java.args`), for the check of specification files (`check.args`) and for the draft from an API document (`draft.args`), the image's defaults (`application-defaults.properties`) and a log configuration that writes JSON (`log4j2-logstash.xml`). | root only |
| `/opt/dc/plugins` | The folder of the plug-ins of others, empty. See [Adding plug-ins](#adding-plug-ins). | root only |
| `/conf` | The configuration files, a declared volume. | the user `dc` |
| `/certs` | Certificate bundles, a declared volume. The server reads them only when `data.collector.certs.directory` is `/certs`. | the user `dc` |
| `/var/lib/dc` | The server's data directory and home: the log file `application.log`, the integrity check indexes and the local store of host state in `lmdb`, and the files of a topic in `storage` ([A topic as files](#a-topic-as-files)). | the user `dc` and the group root |
| `/rawdata` | A directory for the files of a content store. No key points at it by default. | the user `dc` and the group root |

The image's defaults, in `/opt/dc/application-defaults.properties`, name the folder of the plug-ins
(`data.collector.plugins.directory`), the directory of the indexes (`data.collector.lmdb.directory`) and
the directory of a topic's files (`data.collector.dump.directory`).

This is the image as it ran:

```console
$ docker exec dc sh -c 'id; pwd; ls /opt/dc; ls /var/lib/dc /var/lib/dc/lmdb'
uid=10001(dc) gid=10001(dc) groups=10001(dc)
/opt/dc
application-defaults.properties
check.args
classpath
draft.args
java.args
lib
log4j2-logstash.xml
plugins
/var/lib/dc:
application.log
lmdb

/var/lib/dc/lmdb:
_host-limits
$ docker exec dc touch /opt/dc/x
touch: /opt/dc/x: Permission denied
```

### How it runs

- The server runs as the user `dc`, uid 10001, group 10001. `/var/lib/dc` and `/rawdata` belong to `10001:0` and the
  group can write them, so a container started with another `--user` in group 0 runs as well.
- The server cannot change what it runs: everything under `/opt/dc` belongs to root, with directories 755 and files
  644. A file named by a relative path is a file under `/opt/dc` and cannot be written. Give a heap dump or a flight
  recording a path under `/var/lib/dc` or `/tmp`.
- It listens on port 9990 (`data.collector.server.port`). Port 9992 is declared for JMX, which is off.
- The image declares no health check. Whoever runs it asks the [health endpoints](#health), with the bearer token,
  as the stack does ([The stack](#the-stack)).
- Nothing in `/var/lib/dc` is a declared volume. Mount a volume there to keep the store of host state and the
  integrity check indexes when the container is replaced.

### The configuration of a container

The server reads its configuration from these sources, a later one winning for a key:

1. `application-defaults.properties` in the server, then the image's file of the same name in `/opt/dc`.
2. `/conf/application-defaults.properties`, `/conf/application.properties` and `/conf/application-override.properties`,
   each when it is there.
3. Every environment variable whose name starts with `DC_`, as the key after the prefix:
   `DC_data.collector.server.port` sets `data.collector.server.port`.
4. Every system property, given with `-D` in `JAVA_TOOL_OPTIONS`.

Values are taken as they are written. [Configuration](configuration.md) has the rules and every key.

The image reads these environment variables besides the `DC_` ones:

| Variable | Set in the image | What it does |
|---|---|---|
| `JAVA_TOOL_OPTIONS` | no | Options of the JVM and system properties, such as `-Xmx2g` or `-Dlog4j2.configurationFile=/conf/log4j2.xml`. Every `java` of the image reads it, the tools of the debug image too. |
| `JDK_JAVA_OPTIONS` | no | Options of the JVM that only the `java` that starts dc reads. Use it for options that open a port. |
| `LOG4J_LEVEL` | no | The level of the log of dc and of the libraries: `INFO` when it is not set. The rawdata client logs at `INFO` whatever it says. The system property `log4j2.level` wins over it. |
| `LOG4J_FILE` | `/var/lib/dc/application.log` | The file the default log configuration writes besides the console. |
| `JAVA_HOME`, `DC_HOME`, `HOME` | `/opt/java`, `/opt/dc`, `/var/lib/dc` | Where Java, dc and the server's home are. |

The secrets client keeps secret values in memory that it locks. A container whose limit of locked memory is too small
for it fails with `Cannot lock`. Raise the limit (`docker run --ulimit memlock=8388608`, or `ulimits: memlock` in
compose, as the stack's setup `encrypted` does), or let the guarded memory be swapped with the value `preferred` of the
key `safe.memory.lock` of the secret store in question, such as
`data.collector.content.rawdata.encryption.safe.memory.lock` ([Security](security.md#secret-stores) lists the
prefixes).

### Diagnostics with the debug image

The tools of the JDK run in the container and attach to the server, the process with the number 1:

```console
$ docker exec dc jcmd 1 VM.version
1:
OpenJDK 64-Bit Server VM version 27.0.1.1+4
JDK 27.0.1.1
```

```sh
docker exec <container> jstack 1
docker exec <container> jcmd 1 GC.heap_dump /tmp/dc.hprof
docker cp <container>:/tmp/dc.hprof .
```

No image turns on remote JMX or a debugger. Turn them on with `JDK_JAVA_OPTIONS`, which only the `java` that starts
dc reads. In `JAVA_TOOL_OPTIONS` a tool such as `jcmd` would read the same options and try to open the same port.
Only the debug image has the parts of Java that remote JMX needs. These options open JMX on port 9992, on localhost
of the machine only. In a run with them, `jcmd` and the server went on answering, and the port took connections:

```sh
docker run -d --name dc-debug -p 127.0.0.1:9990:9990 -p 127.0.0.1:9992:9992 \
  -e JDK_JAVA_OPTIONS="-Dcom.sun.management.jmxremote.port=9992 -Dcom.sun.management.jmxremote.rmi.port=9992 \
    -Dcom.sun.management.jmxremote.authenticate=false -Dcom.sun.management.jmxremote.ssl=false \
    -Djava.rmi.server.hostname=127.0.0.1" \
  -e DC_data.collector.server.authentication.secrets.provider=mounted \
  -e DC_data.collector.server.authentication.secrets.mounted.directory=/dc-secrets \
  -e DC_data.collector.server.authentication.bearer.secret=bearer-token \
  -v "$PWD/secrets:/dc-secrets:ro" data-collector:dev
```

A tool such as VisualVM then connects to `localhost:9992`. JMX without a password gives anyone who reaches the port
the whole of dc. Publish the port on localhost only, as here, and use the debug image for as long as the
investigation takes.

## Starting

The server needs a bearer token before it starts: every endpoint requires one. The token is a secret, read with a
secret store, here a file `bearer-token` in a mounted directory. [Security](security.md) tells how the token is made,
how long it must be, and which secret stores can hold it.

```sh
mkdir -p secrets && openssl rand -hex 32 > secrets/bearer-token
chmod 755 secrets && chmod 644 secrets/bearer-token
docker run -d --name dc -p 127.0.0.1:9990:9990 \
  -e DC_data.collector.server.authentication.secrets.provider=mounted \
  -e DC_data.collector.server.authentication.secrets.mounted.directory=/dc-secrets \
  -e DC_data.collector.server.authentication.bearer.secret=bearer-token \
  -v "$PWD/secrets:/dc-secrets:ro" \
  data-collector:dev
```

The directory and the file are readable by all, because the container's user, 10001, must read them. Give them a
group the container runs with instead, where others share the machine.

The server does this when it starts, in this order:

1. It reads the configuration. The configuration is read once; a change needs a new start.
2. It loads the plug-ins of `/opt/dc/plugins`. One that cannot be loaded stops the start.
3. It opens the content store, the second content store that recovery writes with, and the store of host state.
4. It makes its services (tasks, integrity checks, recovery, and the files of a topic when they are asked for) and its
   endpoints.
5. It reads the bearer token, and opens its port. Until then no request is answered.

The server has started when the log says `Server started`. These are lines of a start of the image as it comes:

```
01:38:30.690 [main] INFO  UndertowApplication - Initializing Data Collector server ...
01:38:32.080 [main] INFO  RawdataContentStoreProvider - Content store: rawdata
01:38:32.080 [main] INFO  RawdataContentStoreProvider - Rawdata client provider: memory
01:38:32.080 [main] INFO  RawdataContentStoreProvider - Rawdata encryption enabled: false
01:38:32.096 [dc-host-limits-store] INFO  LmdbEnvironment - Create Lmdb database with numberOfDbs: 3, size: 52428800
01:38:32.749 [main] INFO  UndertowApplication - Authentication provider: bearer
01:38:32.785 [main] INFO  UndertowApplication - Started Data Collector. PID 1
01:38:32.785 [main] INFO  UndertowApplication - Listening on 0.0.0.0:9990
01:38:32.786 [main] INFO  Server - Server started in 2164ms..
```

A start that fails ends the process with exit code 1, and the log ends with the reason. A plug-in folder that held
no jar:

```
Exception in thread "main" io.descoped.dc.api.internal.PluginException: Plug-in 'empty': holds no jar
```

A store of host state that the server does not have:

```
Exception in thread "main" java.lang.IllegalArgumentException: data.collector.limits.store names no store of host
  state this server has; it has local and postgres
```

A message of a start that fails names the key, never its value.

## Stopping

`docker stop` sends the signal TERM to `java`, and the server stops in this order:

1. It closes its port. A request after this gets no answer.
2. It cancels every running task and waits for them, at most `data.collector.worker.stop-timeout` (`PT30S`
   by default) in all.
3. It stops writing the files of a topic, when it writes them, and waits at most a second for that.
4. It stops the integrity checks and waits as long as for the tasks, and then the recoveries, as long again.
5. It closes the content stores, and the store of host state, which writes what the host limiter learned since it
   last wrote.

The container then ends with exit code 143. The three waits add up to three times the key, 90 seconds by default.
Docker ends a container by force 10 seconds after `docker stop` unless it is given longer, so give dc more than the
three waits: `docker stop -t 100 <container>`, and `stop_grace_period: 100s` in a compose file of your own. A
container ended by force has not closed its content store, and a topic may lose what was written last.

A task that a stop cancels ends as a cancelled task. What it wrote stays in its topic, and every complete
[page](../glossary.md#page) is kept with its [page mark](../glossary.md#page-mark). A later task of the same
specification on the same topic [resumes](../glossary.md#resume) after the last complete page, and a crawl after its
last commit record. [Concepts](concepts.md) tells what a resume keeps. The server does not start the tasks of an
earlier run again by itself; whoever runs dc submits them again.

In a run a task was submitted and the container was stopped a second later. `docker stop` returned after 0.64
seconds, and the container ended with exit code 143.

Not finished: the log of a stop ends with `ShutdownHook triggered..` and Undertow's `stopping server`. The logging
library stops itself when the process is told to stop, at the same time as the server, so what the server does after
those lines, such as cancelling its tasks and `Leaving.. Bye!`, is not written to the console or to the file. The
console then shows `Unable to register Log4j shutdown hook because JVM is shutting down`.

**A full disk.** A task whose content store cannot write fails, and says why. No restart is needed: once there is
room, a new task on the topic goes on. Its first write uploads what the failed task left on the disk, in order, and the
task resumes after its last complete page. While the disk is still full, a new task on the topic fails the same way,
and the next one tries again. When `/rawdata` holds the topics too (the `filesystem` provider), their uploads failed as
well, and the rawdata client holds every upload back for 30 seconds
(`avro-file.upload.circuit-breaker.open-seconds`): a task in that time fails with `the store is unavailable: the
circuit breaker is open`, and one after it goes on.

In a run whose `/rawdata` filled up, a Brreg task ended `FAILED` with `No space left on device` after 980 entries and
49 complete pages. The same task again, while the disk was full, failed at once. After room was made, on the same
server, the same task went on and completed, and the topic held each position once, its pages in order.

## The stack

`data-collector-server/compose.yaml` is a whole dc on one machine, for development and for trying dc: the server,
built from the repository, and a Lightpanda browser for the crawls that render their pages. The repository's
`justfile` starts it (`just up`), and [Getting started](getting-started.md) walks through it. It is for one machine:
the passwords of its setups are written in the files, and it is not for anything else.

By default the topics are Avro files in `data-collector-server/local/rawdata`, on the machine, where they can be
opened. A setup is a file next to `compose.yaml` that changes it, named after `just up`, and several go together
(`just up postgres encrypted metrics`):

| Setup | File | What it changes |
|---|---|---|
| `acme` | `compose.acme.yaml` | A stand-in for the made-up Acme API at `https://api.example.com`, which the documentation's examples collect from ([`examples/compose/acme`](../../examples/compose/acme/README.md)). |
| `postgres` | `compose.postgres.yaml` | The topics in PostgreSQL 18 (rawdata's provider `postgres`, the database `rawdata`, user and password `dc`), kept in the volume `postgres`, and Adminer on port 8980 to look at them. |
| `encrypted` | `compose.encrypted.yaml` | The content of every topic encrypted, its key the file `local/secrets/content-key`, 32 random bytes that `just` makes the first time, read with the secrets provider `mounted`. It raises the container's limit of locked memory. |
| `metrics` | `compose.metrics.yaml` | Prometheus on port 9090, which reads dc's metrics with its token, and Grafana on port 3000, with that Prometheus as its data source. |
| `gcs` | `compose.gcs.yaml` | The topics in a bucket of Google Cloud Storage: `GCS_BUCKET=<bucket> just up gcs`, with a service account's key in `local/certs/gcs/service-account.json` (or the path in the container `GCS_KEY_FILE` names). |
| `s3` | `compose.s3.yaml` | The topics in a bucket of Amazon S3: `S3_BUCKET=<bucket> S3_REGION=<region> just up s3`, from a shell with AWS credentials in `AWS_ACCESS_KEY_ID`, `AWS_SECRET_ACCESS_KEY` and `AWS_SESSION_TOKEN`, which the file passes on by name. |

- **The image.** `just up` builds the jars and the image, `data-collector:dev` (the regular variant), each time.
  `DC_IMAGE` names another image to run.
- **Ready.** The server's container has a health check that asks `/health/ready` with the token, and `just up` waits
  until it passes. The browser's has one too, and the server starts once the browser is healthy.
- **The user.** The server runs as the user who starts it, in group 0 (`DC_USER`, which `just` sets), so what it
  writes in `local/` is that user's.
- **The token.** `just` makes the bearer token once, as the file `data-collector-server/local/secrets/bearer-token`,
  readable by its owner only, and the compose file gives it to the server as a compose secret in `/run/secrets`.
  `just run`, `just tasks`, `just health` and `just stop` send it.
- **Configuration of your own.** `local/conf` is mounted as `/conf`: keys in `local/conf/application.properties` are
  added to those of the compose file, whose `DC_` variables win over the file. `just restart` restarts the server
  after a change.
- **Certificates.** `local/certs` is mounted as `/certs`, for the specifications that use business certificates.
  [Security](security.md) tells how a bundle is laid out.
- **Secrets of the specifications.** `local/secrets/specs` is mounted as `/secrets`, read-only, apart from the
  server's token and content key: a `secret '...'` of a
  specification is a file there named by the secret, read with `data.collector.secrets.provider=mounted` and
  `data.collector.secrets.mounted.directory=/secrets` in `local/conf/application.properties`. Each secret also needs
  the origins it may go to, `data.collector.credentials.<name>.origins`, or a run that reads it is refused
  ([Security](security.md#secrets-in-a-specification)).
- **The ports.** Every port is published on 127.0.0.1 only, so dc and the services beside it are not reached from
  other machines. `DC_PORT`, `DC_JMX_PORT`, `ACME_PORT`, `ADMINER_PORT`, `PROMETHEUS_PORT` and `GRAFANA_PORT` move
  one that is taken (`DC_PORT=9991 just up`).
- **JMX.** `just jmx` restarts the server with remote JMX on port 9992, for VisualVM: no authentication and no TLS, on
  this machine only. Only the debug image has remote JMX, and on any other the server stops as it starts: build it
  ([The image](#the-image)) and run `DC_IMAGE=data-collector:debug just jmx`.
- **Stopping.** `just down` stops the stack and keeps `local/` and the volumes; `just clean` removes the volumes and
  `local/rawdata` too.

Other recipes work with the stack: `just logs` follows the server's log, `just check <files>` and `just draft <file>`
run the image's commands on the stack's image ([Checking a specification file](#checking-a-specification-file),
[Drafting from an API document](#drafting-from-an-api-document)), and `just dev` runs the server from the build
without Docker, as the image runs it. `just` with no recipe lists every recipe.

### A crawl through a browser

`examples/compose/crawl` runs dc built from the repository, two Lightpanda browsers of 5 pages each and a small site,
and a container that runs once: it submits `crawl.dc`, waits until its task has ended and lists what was collected.
The configuration in `conf/application.properties` writes the topics as Avro files in the volume `rawdata`, names the
two browsers, and writes the messages of the topic `demo-site` as files too ([A topic as files](#a-topic-as-files)).

```sh
./mvnw -pl data-collector-server -am clean package -DskipTests
cd examples/compose/crawl
mkdir -p secrets && openssl rand -hex 32 > secrets/bearer-token
chmod 755 secrets && chmod 644 secrets/bearer-token
docker compose up --build
```

dc is published on `127.0.0.1:9990` (`DC_PORT` moves it), and no browser publishes a port. The network has the prefix
`10.231.77` (`CRAWL_NET` moves it). `docker compose down -v` stops the setup and removes what was collected.
[Crawling](crawling.md) tells how a crawl is written and run.

### A journey through a browser

`examples/compose/journey` runs dc built from the repository, a Chromium on a network of its own, the egress proxy
Squid that is the browser's only way out, a small site to log in to, a container that makes the content key and the
typed password once, and a container that runs `journey.dc` once and says how it ended. It is started the same way,
in `examples/compose/journey`. The network `browser` is internal: the browser reaches nothing but the proxy. Besides
the browser, only dc, the proxy and the container that runs `journey.dc` are on it. Its configuration encrypts the
topic, binds the typed password to the site's origin and lists that origin in
`data.collector.journey.allowed-origins`. [Logins](logins.md) tells how a journey is written.

## Adding plug-ins

The image ships the plug-ins of this repository (`rawdata`, `discarding`, `css`, `browser`, `sharepoint`, `postgres`,
`odata` and `openapi`, see [What is in each image](#the-image)), so they need nothing added. A plug-in of your own, or
of another, adds a query language, a provider of functions or signers, a fetcher, a connector, a content store, a
store of host state, a processor, an engine observer or a reader of API documents. The server loads the plug-ins of the
folder `data.collector.plugins.directory`, in the image `/opt/dc/plugins`, when it starts.
[Configuration](configuration.md) has the key.

- Each plug-in is a folder of its own in that folder, with its jar and the libraries it brings, directly in it. The
  name of the folder is the plug-in's name in the log. A file or folder whose name starts with `.` is passed over.
- A jar directly in the folder of the plug-ins, a plug-in's folder with no jar, a folder inside a plug-in's folder, or
  a plug-in that cannot be loaded stops the start, naming the plug-in. dc starts with all its plug-ins or not at all.
- When the key is not set, or names a folder that is not there, no plug-in is loaded and the start goes on. A key that
  names a file stops the start.
- Two plug-ins cannot give the same name, and no plug-in can take a name dc has, one the image ships included.
- A plug-in requires no module of dc but its plug-in API, and of Java only the modules the image's runtime holds
  ([The SDK](../developer/sdk.md#the-modules-of-the-jdk) lists them). One that requires another does not load.
- The check of specification files and the draft command load the plug-ins the same way, so a specification that uses
  a plug-in's feature is checked as the server checks it.

A plug-in is code that runs with the server's rights. Install only plug-ins you trust.

Mount the plug-ins on the folder. A plug-in whose libraries dc does not have gets them in its folder beside its jar.
Here the plug-in is the query language `lines` of the repository's plug-in template (`examples/plugin-template`),
whose jar is `dc-lines-<version>.jar`:

```sh
mkdir -p dc-plugins/lines
cp dc-lines-*.jar dc-plugins/lines/
docker run -d --name dc -p 127.0.0.1:9990:9990 -v "$PWD/dc-plugins:/opt/dc/plugins:ro" ... data-collector:dev
```

or build an image of your own that holds them:

```dockerfile
FROM descoped/data-collector
COPY dc-lines-*.jar /opt/dc/plugins/lines/
```

A plug-in that is loaded from the folder is one line of the log, with what it gives:

```
01:49:59.038 [main] INFO  Plugins - Plug-in lines: query language lines
```

`GET /language` then lists its feature beside those of dc and of the plug-ins the image ships:

```console
$ curl -s -H "Authorization: Bearer $TOKEN" http://localhost:9990/language \
    | jq -r '.features[] | "\(.feature) \(.version) \(.kind)"'
core 1 core
api 1 domain
crawl 1 domain
journey 1 domain
auth 1 domain
css 1 query-language
jq 1 query-language
lines 1 query-language
regex 1 query-language
xpath 1 query-language
browser 1 fetcher
sharepoint 1 connector
```

A jar directly in the folder:

```
Exception in thread "main" io.descoped.dc.api.internal.PluginException: data.collector.plugins.directory holds the jar
  thing.jar outside a plug-in's folder: each plug-in is a folder of its own, with its jar and its libraries
```

What a plug-in author must know is in [The SDK](../developer/sdk.md).

## The browsers

dc runs no browser in its own image. A browser runs in a container of its own, from its official image, pinned by its
digest, and dc talks to it over the Chrome DevTools Protocol. Whoever reaches a browser's DevTools port drives a
browser inside your network, so publish that port on no address another machine can reach.

### Lightpanda, for the fetcher `browser`

A crawl or a request that says `fetch with browser` has its pages rendered in Lightpanda. The fetcher `browser` is in
the image; a deployment adds the browsers and two keys. [Crawling](crawling.md) tells when a page goes through the
browser.

```sh
docker network create crawl
docker run -d --name lightpanda --network crawl -e LIGHTPANDA_DISABLE_TELEMETRY=true \
  lightpanda/browser:1.0.7@sha256:7572ed0f6b9e40082bccdc9b7a5d70958f2fb4ab84741419271e1d45919fbc28 \
  /bin/lightpanda serve --host 0.0.0.0 --port 9222 --cdp-max-connections 5 --block-private-networks \
  --advertise-host lightpanda
```

- `--advertise-host` is the name dc reaches the browser by, the host of its URL in `data.collector.browser.endpoints`.
  Lightpanda refuses a connection under another name. So each browser is a service of its own, with a name of its own,
  and replicas behind one name do not work.
- `--network crawl` puts the browser on a network made with `docker network create`, where containers reach each
  other by name. Put dc's container there too (`docker network connect crawl dc`). On Docker's default network a
  name does not resolve.
- `--block-private-networks` keeps the pages from private addresses. dc checks the address of each request of a page
  with its [address guard](../glossary.md#address-guard), and Lightpanda checks again the address it connects to. A
  site on a private network that dc may reach is let through with `--block-cidrs -<address>/32`, as
  `examples/compose/crawl` does for its site.
- `--cdp-max-connections` is the pages the browser renders at once, the same number as
  `data.collector.browser.slots-per-endpoint`.
- `LIGHTPANDA_DISABLE_TELEMETRY=true` stops Lightpanda from sending usage data.

The keys: `data.collector.browser.endpoints` lists the browsers (`ws://lightpanda:9222/`),
`data.collector.browser.slots-per-endpoint` the pages of each (5 by default), and
`data.collector.browser.page-requests` the most requests a page may make besides its document (100 by default).
[Configuration](configuration.md) has them. Each request a page makes waits for dc's host limiter as dc's own requests
do, and counts against the limits of its host
([Crawling](crawling.md#pages-made-by-scripts-the-browser)).

### Chromium behind an egress proxy, for journeys

A journey runs a login in Chromium, from the image `chromedp/headless-shell`, unchanged. dc uses each browser once:
when a session ends it closes the browser, whose process ends, and the platform starts a fresh one.

```sh
docker run -d --name chromium --network browser --restart always \
  chromedp/headless-shell:159.0.8154.59@sha256:fe9b51771f64909f53ecc9386f2b459ffc671a829f780d8d55ae2b898ab2291f \
  --proxy-server=http://egress:3128 '--proxy-bypass-list=<-loopback>' \
  --force-webrtc-ip-handling-policy=disable_non_proxied_udp --disable-background-networking
```

- **Restart.** Run each browser with `restart: always` in compose, or as a Deployment. Docker waits longer before each
  restart of a container that ran less than ten seconds, so journeys in quick succession wait for the browser. More
  browsers, each an endpoint of `data.collector.browser.chromium.endpoints` (its `http://` URL with host and port,
  such as `http://chromium:9222`), take more sessions at once.
- **The network.** Put the browser on a network of its own that reaches nothing but the egress proxy (in compose,
  `internal: true`), and publish its port nowhere.
- **The egress proxy.** It is the session's only way out. dc sets it on each session
  (`data.collector.browser.chromium.egress-proxy`), and refuses to open a session without it. It lets through the
  hosts the journeys go to, the site and its identity provider, and refuses loopback, private, link-local, shared and
  metadata addresses whatever name leads there. It logs no URL. `examples/compose/journey/egress/squid.conf` is such a
  proxy, for Squid (`ubuntu/squid:7.2-26.04_stable`). Start the browser with `--proxy-server` of the same proxy and
  `--force-webrtc-ip-handling-policy=disable_non_proxied_udp`, so its own traffic and WebRTC do not go around it.
- **The origins.** List the origins of each journey in `data.collector.journey.allowed-origins`, as the proxy lists
  their hosts. dc refuses a journey that opens or waits for another origin before a browser opens.
- **Encryption.** A journey that gives a login its session runs only to an encrypted topic, so the content store needs
  its keys (`data.collector.content.rawdata.encryption.keys`). [Security](security.md#encryption-of-content) tells how
  the keys are given, and [Logins](logins.md#typed-secrets) how a secret the journey types is.

## The store of host state

The host limiter of the server decides how many requests go to each host at once, and how fast. What it learned of a
host, a block of the host, and what was spent of each [budget](../language/api.md#budgets-and-costs) of the host's
units are kept in the store of host state, so they outlive a restart of the server. A block still in force after a
start holds. [Concepts](concepts.md) tells what the limiter does as a user meets it.

### One instance: `local`

As it comes, the server keeps the state in a database in the directory `_host-limits` under
`data.collector.lmdb.directory`, in the image `/var/lib/dc/lmdb/_host-limits`. No topic can have that
name, so no integrity check removes it. Mount a volume on `/var/lib/dc` to keep it when the container is replaced.

It is written at once on a block and when a block is cleared (`DELETE /limits/<host>`), and otherwise at most once a
minute for each host whose state changed, and when the server stops. A crash loses at most the last minute of what was
learned, never a block. A store that cannot be opened stops the start. A write that fails later is logged with the
host's name and counted in the health section `host-state-store`, and no task fails for it.

A database that LMDB cannot read, as a damaged disk can leave it, stops the start too. dc does not make it anew by
itself, since it may hold a block in force. In a run whose `data.mdb` was overwritten in part, the start ended with:

```
Exception in thread "main" java.lang.IllegalStateException: The store of host state local cannot be opened:
  _host-limits under data.collector.lmdb.directory is not a database it can read
  (Env.FileInvalidException). Remove that directory to start without what the host limiter learned and without the
  blocks in force
```

Removing `/var/lib/dc/lmdb/_host-limits` let the server start. It then learns each host anew, from one request at once,
and a block it had kept is gone: wait out the cool-down of a host that blocked dc before you send it tasks again. The
indexes of the integrity checks beside it are not touched; a damaged index is made anew by the next
check of its topic ([Integrity check and recovery](#integrity-check-and-recovery)). Only a damaged database gives
this message: a volume dc may not write, a full disk or a read-only file system stops the start with LMDB's own error,
and the store is whole once that is mended.

`data.collector.limits.hosts-kept` is the most hosts it keeps (10000 by default), the one written longest ago dropped
first; a host whose budget instances share now is never dropped for it.

### Several instances: `postgres`

When several instances of dc send to the same hosts from one address, they must press each host no harder together
than one instance would. They do when they share one store, `postgres`, in PostgreSQL 18. Each host then has one
budget, and each instance holds a lease on a share of it, renewed every `data.collector.limits.lease` (10 seconds by
default).

The store `postgres` is a plug-in that the image ships, and it does nothing until `data.collector.limits.store` names
it. The PostgreSQL driver and the secrets client are in the image too. Give each instance the same store:

```properties
data.collector.limits.store=postgres
data.collector.limits.postgres.host=db.internal
data.collector.limits.postgres.database=dc
data.collector.limits.postgres.user=dc
data.collector.limits.postgres.password=dc-limits-password
data.collector.limits.postgres.secrets.provider=mounted
data.collector.limits.postgres.secrets.mounted.directory=/secrets
```

`data.collector.limits.postgres.password` names the secret that holds the password, read with the secret store of
`data.collector.limits.postgres.secrets.*`. TLS to the database is verified, the chain and the host name, unless
`data.collector.limits.postgres.ssl-mode` says otherwise. [Configuration](configuration.md) has every key of the store.

At its first start on a database the store makes its tables, `dc_host_budgets`, `dc_host_leases` and
`dc_host_limits_version`, in `data.collector.limits.postgres.schema` or the user's search path. The user needs
`CREATE` on the schema and `SELECT`, `INSERT`, `UPDATE` and `DELETE` on the tables. A database whose tables are of
another version stops the start.

Not finished: the store asks to make its tables at every start, so the user needs `CREATE` on the schema at every
start, also when the tables are there. A user without it stops the start with `The store of host state postgres
failed (SQL state 42501)`.

The plug-in with a setting left out stops the start too, naming the keys:

```
Exception in thread "main" java.lang.IllegalArgumentException: Provider 'postgres' is missing configuration:
  [data.collector.limits.postgres.host, data.collector.limits.postgres.database, data.collector.limits.postgres.user]
```

A start with the store opened:

```
01:43:39.306 [main] INFO  PostgresHostStateStore - The store of host state postgres is open, its tables of version 2
```

How the instances share:

- **The budget** of a host is the strictest of the ceiling a block left and the `at most n at once` of the tasks of
  every instance on the host, and its spacing the longest that their `at most n per second` or a `crawl-delay` asks.
  While none of them is set, nothing is divided, and each instance learns the host from its own answers.
- **Shares.** The budget is divided among the instances that hold a lease, by what each used. An idle instance gives
  its part to the busy ones. The shares never add up to more than the budget.
- **An instance that stops** gives its leases back. The leases of one that crashes expire three lease periods after
  their last renewal, and its share returns to the others.
- **A block** one instance meets is written to the store at once, and the others take it within one lease period.
  `DELETE /limits/<host>` on any instance clears it for all.
- **When the store cannot be reached**, each host of the instance falls to a safe share, one request at once, until
  its lease is renewed again. An outage never makes dc press harder. The store refuses its calls at once for one lease
  period after it could not reach its database, so no request waits for a timeout.
- **Clocks.** An instance writes the end of its lease by its own clock, and the others read it by theirs. Keep the
  clocks of the instances in step with NTP, with a difference well under the lease period.
- **Several addresses.** The budget is per host. Instances that send from different addresses each set
  `data.collector.limits.egress` to the name of theirs, so each address has a budget of its own.
- **The units of a host** (its [budgets](../language/api.md#budgets-and-costs) of units) are one count for each host,
  whatever `data.collector.limits.egress` says, since a quota belongs to the account. Each instance spends
  only from its [allotment](../glossary.md#allotment) of each budget, which it renews with its lease. An allotment is
  at most what the budget allows on average in two lease periods, and a sixtieth of the budget at once, or more when
  one request costs more. The allotments and what was spent never add up to more than the budget, and what is left
  is divided by what each instance wants. Each instance that holds a lease is owed a small floor of every budget (a
  sixtieth of it, or an equal part of what is left among the instances and one more, if that is less), and the instances
  that renew leave the units for the floors of the others, and for one instance that may join: an instance that starts,
  or has been idle, can send its first requests at once, without waiting a lease period for a busy instance to give
  units back. An idle instance keeps its floor until it is dropped after `data.collector.limits.idle` (10 minutes by
  default), so with many instances on one host the busy ones hold less: with k idle instances a busy one holds about the
  units left less k + 1 floors. With 600 units a minute and 20 instances, 19 of them idle, each floor is 10 units, and
  the busy instance has about 400 of the 600. That costs more renewals, and so more writes to the store, for the busy
  instance. A budget too small for a floor for each instance goes to the instances that renew first. What an instance
  spent reaches the store at its renewal. A request whose allotment is spent waits for a renewal, which comes about a
  second after the last, and for the units within `data.collector.limits.budget-wait`.
- **An instance that crashes** may have spent its allotment: when its lease expires, its allotment counts as spent
  in its window.
- **Units while the store cannot be reached.** An instance spends only what is left of its allotment, until its
  lease would have expired, and then nothing until the store answers again.
- **What the source says** is left raises the count, once, to the budget less that, for every instance, at the
  renewal of the instance that read it.
  What another instance spent before the source answered is in what it says, and counts once.
  A hold (a long `Retry-After`) is written to the store at once, the others take it within one lease period, and
  `DELETE /limits/<host>` on any instance ends it for all.

In a run an instance used a store in PostgreSQL 18. A task ran, and then the database was stopped for 20 seconds and
started again. The log of the instance:

```
01:44:24.200 [dc-host-leases] WARN  HostLimiters - The shared store of host state postgres cannot be reached: each
  host of this instance holds the safe share, one at once, and spends what is left of its allotments of units, until
  its lease is renewed (IllegalStateException)
01:44:50.413 [XNIO-1 task-2] WARN  HostLimiters - The hosts of the store postgres cannot be listed:
  IllegalStateException
01:44:54.459 [XNIO-1 task-2] WARN  HostLimiters - The hosts of the store postgres cannot be counted:
  IllegalStateException
01:45:10.539 [dc-host-leases] INFO  HostLimiters - The shared store of host state postgres is reached again: the
  leases are renewed
```

The two lines in between came from a request to `/health` while the database was away: it could neither list nor
count the hosts the store keeps. `/health/ready` answered `200`, and the section `host-state-store` of `/health` said
so:

```json
{
  "store" : "postgres",
  "hosts" : -1,
  "failures" : 5,
  "shared" : true,
  "reachable" : false,
  "fallback" : 1,
  "egress" : ""
}
```

`fallback` is the number of hosts in their safe share, and `hosts` is `-1` when the store cannot count them.
`GET /limits` shows each host's `share`, `instances` and `fallback` ([REST API](rest-api.md#read-the-limits)).

### Why an instance waits for units

`GET /limits/<host>` on the waiting instance tells how the store shares a host's budgets. The host says
`"shared" : true` and its `egress` when one is set. For each `budgets` entry, `allotment` is what this instance may
spend now, and `store` is what the store keeps of the budget, read once for the whole host without changing it
(`storeRead` says whether that read worked). This is the list `budgets` of one instance on a store in PostgreSQL,
while a task ran against Enhetsregisteret with `budget 60 per 1m` in its `limits` block:

```json
"budgets" : [ {
  "window" : "1m",
  "fixed" : false,
  "units" : 60,
  "spent" : 6,
  "left" : 54,
  "renewsInMillis" : 29715,
  "sourceLeft" : null,
  "heldForMillis" : null,
  "allotment" : {
    "granted" : 20,
    "spent" : 3,
    "left" : 17,
    "renewedAgoMillis" : 15584,
    "expiresInMillis" : 12917
  },
  "store" : {
    "counted" : 3,
    "ended" : 0,
    "others" : 0,
    "othersGranted" : 0,
    "unallotted" : 37
  }
} ]
```

[REST API](rest-api.md#a-budget-on-a-shared-store) has every field.

Read it in this order:

1. **`allotment.left` is above 0:** the instance is not waiting for units. Look at `waiting`, `limit` and `share`
   for the requests at once, and at `block` and `pauseMillis`.
2. **`allotment.left` is 0 and `expiresInMillis` is 0 or `null`:** the lease ended or was never granted. Two signals
   say why, and they differ. `storeRead` is `false` when the store could not be read for this answer. If `fallback`
   is also `true`, the instance cannot renew its lease and spends only what is left of its allotment. A `false`
   `storeRead` with `fallback` `false` is a read that failed alone (the renewals still work). Look at the store,
   `/health` section `host-state-store`, and the host limiter's warnings in the log, such as "The shared store of host
   state ... cannot be reached".
3. **`allotment.left` is 0 and the lease is live:** the instance spent what it was granted, or was granted none. Every
   live instance is owed a floor of each budget (a sixtieth of it, or an equal part among the instances and one more, if
   that is less), and the others leave it free, so an instance that is granted none, or is granted less than its floor,
   is on a budget with no unit left to give: it is spent, held, or every unit of it is in the allotments. An instance
   that has spent its floor, or whose request costs more than its floor, waits for a renewal: it asks for one about a
   second after the last, and it is granted more only of what the others do not hold. `store.unallotted` says what a
   renewal may grant: when it is 0, the units are held. `store.counted` is what every instance has spent in the window,
   and `store.othersGranted` is what the other instances hold now (`store.others` of them). A budget that `counted` has
   used up renews as `renewsInMillis` says; one that other instances hold is divided at their next renewals, by what
   each wants, so an instance that spends nothing gives its part up, down to its floor, within a few lease periods.
4. **`store.ended` is above 0:** an instance's lease ended. Its allotment counts as spent at the next renewal of any
   instance, so those units are gone from the window even when that instance did not spend them.

The numbers hold for one window: `store.counted`, `store.ended` and the live allotments (this instance's
`allotment.granted` and `store.othersGranted`) never add up to more than `units`. The instances' names are not shown.

## Health

| Endpoint | Answer | What it says |
|---|---|---|
| `/ping` | `200`, no body | The process answers HTTP. |
| `/health/alive` | `200`, no body | The same. |
| `/health/ready` | `200` or `503`, no body | `200` while the server runs and no running task has lost its content stream. |
| `/health` | `200`, JSON | The state of the server: its status, the tasks that run and those that ended, the modules, the host limiter's hosts, the store of host state. |
| `/metrics/-/healthy` | `200`, text | The metrics exporter answers. |

Every endpoint requires the bearer token, the health endpoints too. A request without it is answered
`401 Unauthorized` with `WWW-Authenticate: Bearer realm="data-collector"`. A probe of a platform sends the header:

```console
$ curl -s -i http://localhost:9990/health/ready
HTTP/1.1 401 Unauthorized
Connection: keep-alive
WWW-Authenticate: Bearer realm="data-collector"
Content-Length: 0
Date: Sun, 13 Dec 2026 01:38:39 GMT

$ curl -s -i -H "Authorization: Bearer $(cat secrets/bearer-token)" http://localhost:9990/health/ready
HTTP/1.1 200 OK
Connection: keep-alive
Content-Length: 0
Date: Sun, 13 Dec 2026 01:38:39 GMT
```

`/health/ready` asks no content store, no store of host state and no browser. A content store or a database that is
away does not change its answer; the tasks that use it fail, and `/health` and the log say so.

`/health` takes the parameters `config`, `contexts`, `runtime` and `threads`, or `all` for every one, to add the keys
of the configuration (every value shown as `****`), the endpoints, the runtime and the threads. A server that has run
no task yet, with the list `modules` left out here (one entry for each module of dc, of the plug-ins the image ships
and of the Descoped libraries, with its version):

```http
HTTP/1.1 200 OK
Content-Type: application/json

{
  "status" : "UP",
  "application" : {
    "status" : "RUNNING",
    "host" : "0.0.0.0",
    "port" : 9990,
    "since" : "2026-12-13T01:50:00.397Z",
    "now" : "2026-12-13T01:51:07.688Z",
    "uptime" : "0 days, 0 hours, 1 minutes, 7 seconds, 291 millis"
  },
  "worker-history" : [ ],
  "host-limits" : [ ],
  "host-state-store" : {
    "store" : "local",
    "hosts" : 0,
    "failures" : 0,
    "shared" : false,
    "reachable" : true,
    "fallback" : 0,
    "egress" : ""
  }
}
```

[REST API](rest-api.md) has every field. How to use them:

- A liveness probe, one that restarts a process that does not answer, asks `/health/alive`.
- A readiness probe asks `/health/ready`.
- A task's end is seen in `worker-history` of `/health`, newest first, with its `status`, as the script of
  `examples/compose/crawl` reads it. It keeps the 25 tasks that ended last, until the server stops.

## Metrics

`GET /metrics` answers the metrics in the text format of Prometheus. It needs the bearer token, as every endpoint
does: give Prometheus the token in a file, as the stack's setup `metrics` does with `authorization.credentials_file`
(`data-collector-server/compose/prometheus.yml`).

| Metric | Labels | What it counts |
|---|---|---|
| `dc_application_since`, `dc_application_uptime` | | When the server started, in epoch milliseconds, and for how long it has run, in milliseconds. |
| `dc_worker_started_total`, `dc_worker_finished_total` | `specification`, and `status` | Tasks started, and tasks ended by how they ended. |
| `dc_client_request_started_total`, `dc_client_request_completed_total`, `dc_client_request_failure_total`, `dc_client_request_retry_total` | `location`; `statusCode` and `emptyResponse` on the answered ones | Requests to sources: started, answered, failed, tried again. `location` is the scheme, host and port of the URL. |
| `dc_client_request_duration` | `location` | A histogram of how long a request took, in seconds. |
| `dc_pagination_page_total` | `node` | Pages a feed completed, by the feed's name. |
| `dc_parallel_entry_total` | | Items whose steps started. |
| `dc_content_stream_buffer_pagination_entry_count_total`, `dc_content_stream_buffer_entry_document_count_total`, `dc_content_stream_pagination_entry_publish_position_count_total`, `dc_content_stream_pagination_page_publish_count_total` | `topic` | Entries and documents buffered, positions published and pages written, by topic. |
| `dc_content_stream_pagination_entry_publish_position_duration`, `dc_content_stream_pagination_page_publish_duration` | `topic` | Histograms of how long a publish and a page's write took. |
| `dc_host_limit`, `dc_host_in_flight`, `dc_host_spacing_seconds` | `host` | For each host the tasks share: the most requests at once, the requests in flight, and the time between two starts. |
| `dc_host_limit_cut_total`, `dc_host_pause_total`, `dc_host_block_total`, `dc_host_retry_refused_total` | `host` | The host limiter's cuts, pauses for `Retry-After`, blocks, and failed requests it did not try again. |
| `dc_host_budget_units`, `dc_host_budget_left`, `dc_host_units_spent_total` | `host`, `window` | For each [budget](../language/api.md#budgets-and-costs) of a host the tasks share: its units, what is left of it now, and the units spent of it. `window` is the budget's window, such as `1h` or `24h fixed`. The units spent count from when the host limiter made the host's gate: they start again from 0 when a host no task used for `data.collector.limits.idle` is dropped, which `rate()` and `increase()` read as a counter's reset. |
| `dc_host_budget_wait_total`, `dc_host_budget_ended_total` | `host` | Requests that waited for the units of a budget, and tasks whose work on a host a budget ended (`data.collector.limits.budget-wait`). |

The metrics of tasks and hosts appear once a task has run. The metrics of the JVM and the process (`jvm_*`,
`process_*`) are there too, unless `data.collector.metrics.jvm.disabled=true`. After a task of 5 entries, some of
dc's lines:

```
dc_client_request_completed_total{emptyResponse="false",location="https://data.brreg.no",statusCode="200"} 1.0
dc_client_request_started_total{location="https://data.brreg.no"} 1.0
dc_content_stream_buffer_pagination_entry_count_total{topic="enhetsregister"} 5.0
dc_content_stream_pagination_entry_publish_position_count_total{topic="enhetsregister"} 5.0
dc_content_stream_pagination_page_publish_count_total{topic="enhetsregister"} 1.0
dc_host_in_flight{host="data.brreg.no"} 0.0
dc_host_limit{host="data.brreg.no"} 26.0
dc_host_spacing_seconds{host="data.brreg.no"} 0.0
dc_pagination_page_total{node="enheter"} 1.0
dc_parallel_entry_total 5.0
dc_worker_finished_total{specification="Enhetsregisteret",status="COMPLETED"} 1.0
dc_worker_started_total{specification="Enhetsregisteret"} 1.0
```

No label holds a URL's path, a query or a header.

## Logs

The server writes its log to the console and to the file `LOG4J_FILE`, in the image `/var/lib/dc/application.log`,
each line with its time, its thread, its level, its logger and its message. The level is `INFO`, which `LOG4J_LEVEL`
or the system property `log4j2.level` changes for every logger but the rawdata client's. The file grows for as long as
the container lives; it is not rotated.

The image also holds a configuration that writes every event to the console as one line of JSON, with the time in
milliseconds and a field `timeZone` of `UTC`, and no file:

```sh
docker run -e JAVA_TOOL_OPTIONS=-Dlog4j2.configurationFile=/opt/dc/log4j2-logstash.xml ... data-collector:dev
```

A configuration of your own is mounted in `/conf` and named the same way.

What never appears in the log: a secret, a value of the configuration, the value of an `Authorization` header or of
another secret header, and what a login gives. A URL is logged with what a secret, a setting or a call wrote in it
masked. [Security](security.md#what-never-reaches-a-log-or-an-answer) has the whole list. The task setting
`debug=true` writes each response a task fetches to the log at `INFO`, its document included, with its URL and its
secret values masked, and `LOG4J_LEVEL=DEBUG` writes the body of each failed answer. A document may hold what the
source holds about people, so use `debug` and the level `DEBUG` with data you may keep in a log.

## A topic as files

The server can write each message of one topic as files as well, for reading what was collected without a rawdata
client. It does so when `data.collector.dump.enabled=true` and `data.collector.dump.topic` names the topic. The files
go to `data.collector.dump.directory`, in the image `/var/lib/dc/storage`: a folder for the topic, in it a folder for
each position, and in that a file for each part of the message, named by the part and given a suffix for the kind of
content its bytes show. A character of a position or a part other than a letter, a digit, `.`, `-`, `*` and `_` is
encoded in the file name, so no name leaves the folder. The setup `examples/compose/crawl` writes the topic
`demo-site` this way ([A crawl through a browser](#a-crawl-through-a-browser)). [Configuration](configuration.md) has
the keys.

## Integrity check and recovery

dc writes each [position](../glossary.md#position) of a topic once. The integrity check reads a topic and tells
whether a position is in it more than once. Recovery copies a topic with such a position to a new topic, up to a
duplicate. Both are run over HTTP, and [REST API](rest-api.md) has the endpoints and the rule of what a recovery
copies.

`PUT /check-integrity/<topic>` deletes the topic's index if there is one, and reads the topic through the content
store from its first message, keeping each position and message id in an index in
`data.collector.lmdb.directory`, in the image `/var/lib/dc/lmdb/<topic>`. It ends at the topic's
last message, when no message comes for `data.collector.integrity-check.timeout` (`PT15S` by default), or
when it is stopped with `DELETE /check-integrity/<topic>`. Its report is written in `report` under the index. One check
of a topic runs at a time, and a check and a recovery do not work on the same topic at once: the one asked for second
is answered `409 Conflict`. A check of a topic of 5 entries:

```console
$ curl -s -i -X PUT -H "Authorization: Bearer $TOKEN" http://localhost:9990/check-integrity/enhetsregister | head -1
HTTP/1.1 201 Created
$ curl -s -H "Authorization: Bearer $TOKEN" http://localhost:9990/check-integrity/enhetsregister
{
  "topic" : "enhetsregister",
  "status" : "CLOSED",
  "started" : "2026-12-13T01:41:45.786Z",
  "ended" : "2026-12-13T01:41:45.792Z",
  "since" : "0 days, 0 hours, 0 minutes, 0 seconds, 6 millis",
  "firstPosition" : "916627939",
  "lastPosition" : "989061593",
  "currentPosition" : "989061593",
  "checkedPositions" : 5,
  "averageCheckedPositionsPerSecond" : 833.34,
  "duplicatePositions" : 0,
  "affectedPositions" : 0
}
$ docker exec dc ls -R /var/lib/dc/lmdb
/var/lib/dc/lmdb:
_host-limits
enhetsregister

/var/lib/dc/lmdb/_host-limits:
data.mdb
lock.mdb

/var/lib/dc/lmdb/enhetsregister:
data.mdb
lock.mdb
report

/var/lib/dc/lmdb/enhetsregister/report:
01a26d10-2abd-7a48-a12f-4071cd8b1988.json
summary.json
```

`PUT /recovery/<topic>?toTopic=<target>` copies the topic to the target topic, from the index of an integrity check of
the topic, and stops at the duplicate that the index names. Run the integrity check first: a topic whose index has no
duplicate position is not recovered. The copy is written through a second content store, with the same configuration
and the same encryption keys, so an encrypted content is decrypted and encrypted again for its new place. Keep every
key listed for as long as a topic it encrypted may be recovered. After the copy, recovery reads the target topic from
the last copied message and writes what follows it to `report/tail-report.json` under the target's index.

Use the integrity check when a topic must be known to hold each position once: after a crash of the host or of the
content store, or before a system that requires each position once reads the topic. Use recovery when the check found
a duplicate.

Not finished: the integrity check and the topic's files ([A topic as files](#a-topic-as-files)) read a topic through
one reader. A check of the topic the server writes as files counts no position, ends `CLOSED` after
`data.collector.integrity-check.timeout`, and stops the files until the server restarts. Check a topic while the files
are written of another one, or with `data.collector.dump.enabled` off.

The indexes and reports stay in `/var/lib/dc/lmdb` until the next check of the same topic removes them. The server
keeps the checks and recoveries since its start in memory; after a restart only their directories are listed.

## Checking a specification file

The image has a second command, which checks specification files as `POST /specifications/validate` checks a
specification, and runs nothing: no server, no port, no topic, no connection and no bearer token. It is `java` with the
arguments in `/opt/dc/check.args`, so it works in the distroless image too, which has no shell. The file `broken.dc`
of this run held a specification with no function:

```dc
specification broken "x" {
  uses api 1
  topic "t"
}
```

```console
$ docker run --rm -v "$PWD/enhetsregisteret-test-spec.dc:/spec.dc:ro" -v "$PWD/broken.dc:/broken.dc:ro" \
    --entrypoint java data-collector:dev @/opt/dc/check.args /spec.dc /broken.dc; echo "exit $?"
/spec.dc: valid
/broken.dc: ERROR syntax.missing (specification) [0-13] at /broken.dc:1:1: the specification has no function (get,
  post, put, delete, feed, crawl, journey, sharepoint), which it must have
exit 1
```

It prints one line for each [diagnostic](../glossary.md#diagnostic) on standard output, the file first and where in
the file the diagnostic is, or one line that says the file is valid. Several files are checked in the order given.

| Exit status | When |
|---|---|
| `0` | No file has an error. A file with warnings only prints them. |
| `1` | A file has an error, a mistake of its text included. |
| `2` | A wrong call: no file named, a file that is not there or cannot be read, or a plug-in that cannot be loaded. One line on standard error says which, and no file is checked. |
| `3` | The check itself failed on a file. The fault is in dc. One line on standard error names the file and the kind of failure, and the files after it are not checked. |

```console
$ docker run --rm --entrypoint java data-collector:dev @/opt/dc/check.args /nothere.dc; echo "exit $?"
/nothere.dc: no such file
exit 2
```

The check loads the plug-ins the image ships and those of `/opt/dc/plugins`, so mount the others there as for the
server. It reads the configuration for the folder of the plug-ins alone, so it does not see whether the server has a
setting a specification reads. Its log has warnings and errors only, on standard error, whatever log configuration
`JAVA_TOOL_OPTIONS` names. `POST /specifications/validate` checks a specification the same way on a running server
([REST API](rest-api.md#check-a-specification)). From a checkout, `just check <files>` runs the check in the stack's
image.

Not finished: the command writes its output in the container's character set, which is ASCII, so a letter outside ASCII
that a line quotes from the text is written as `?`. Give the encoding before the arguments,
`java -Dstdout.encoding=UTF-8 -Dstderr.encoding=UTF-8 @/opt/dc/check.args ...`, to keep it. The draft command has the
same fault ([Drafting from an API document](drafts.md#the-command)).

## Drafting from an API document

The image has a third command, which reads an API document, such as an OData service's `$metadata` or an OpenAPI
document, and writes a first specification from it for a person to review. It runs nothing either. It is `java` with the
arguments in `/opt/dc/draft.args`, and it reads the document with the OData and OpenAPI readers (`odata`, `openapi`) the
image ships and with any reader among the plug-ins of `/opt/dc/plugins`. Without `--resource` it lists what the document
has, here the made-up help desk of the OpenAPI reader's tests
(`plugins/apidoc-openapi/src/test/resources/documents/helpdesk.yaml`):

```console
$ docker run --rm -v "$PWD/helpdesk.yaml:/document:ro" \
    --entrypoint java data-collector:dev @/opt/dc/draft.args /document; echo "exit $?"
/tickets
/tickets/{ticket}/comments
/agents
/groups
/events
/macros
/views
/ticket-fields
exit 0
```

[Drafting from an API document](drafts.md#the-command) tells its options, its exit status and how to read a draft.
