---
title: "Running dc"
description: >-
  Run the image, persist its storage, run several servers, add plug-ins and browsers, monitor health and metrics, and
  check a topic.
order: 10
---

# Running dc

This guide is for operators of the dc server. It covers the image, dc's storage, several servers that share hosts,
plug-ins, the browsers, health, metrics and logs, and the integrity check and recovery of a topic.
[Configuration](configuration.md) lists every key this guide names, and [Security](security.md) explains what dc
protects and why.

The output on this page comes from the image built from the repository, tagged `data-collector:dev`, or from the stack
with the Acme stand-in ([How the examples were run](getting-started.md#how-the-examples-were-run)).

## The parts of a running dc

dc is one process, the server. It accepts [specifications](../glossary.md#specification) over HTTP and runs each as a
[task](../glossary.md#task), which writes what it collects to a [topic](../glossary.md#topic). The configuration selects
the components around the server:

| Part | What it is | Where it runs or stores data |
|---|---|---|
| Content store | Stores the topics. | `rawdata` by default, through a provider: memory, files, PostgreSQL, Google Cloud Storage or Amazon S3. |
| Host state store | Stores the [host limiter](../glossary.md#host-limiter)'s learned limits for each host, and the active blocks. | `local`, in the server's data folder, or `postgres` for several servers. |
| Secret store | Provides the server's token, the content keys and the secrets of specifications. | Mounted files, Google Secret Manager or AWS Secrets Manager. |
| Browsers | Lightpanda for the fetcher `browser`, and Chromium behind an egress proxy for journeys. | Separate containers, never in dc's image. |
| Plug-ins | Query languages, fetchers, connectors, stores and more. | dc's own in the image; others in `/opt/dc/plugins`. |

```mermaid
flowchart LR
    accTitle: The parts around a running dc server
    accDescr: A client calls the dc server with its token. The server sends requests to sources, drives Lightpanda and Chromium, writes to the content store and the host state store, and reads the secret store. Prometheus reads its metrics.
    client[Client] -->|HTTP with the token| dc[dc server]
    dc -->|requests| sources[Sources]
    dc -->|DevTools protocol| lightpanda[Lightpanda]
    dc -->|DevTools protocol| chromium[Chromium]
    chromium --> proxy[Egress proxy] --> sites[Sites of journeys]
    lightpanda --> sources
    dc --> content[(Content store)]
    dc --> hoststate[(Host state store)]
    dc --> secrets[(Secret store)]
    prometheus[Prometheus] -->|/metrics| dc
```

By default, the server stores its topics in memory, and they are lost when it stops. Use this default only to try dc.
[Storage](#storage) describes how to persist them.

## The image

dc is built as an image in three variants of the same server, each for Linux on amd64 and arm64:

| Variant | Target | Use |
|---|---|---|
| regular | `regular`, the default | A shell and the busybox tools (`sh`, `ls`, `ps`, `wget`, `top`, `vi`), for inspecting a running container. |
| distroless | `distroless` | No shell and no program but `java`. For production. |
| debug | `debug` | The regular image with the JDK's tools for diagnostics, JFR, heap dumps, remote JMX and a debugger. |

The image is built from the Maven build output. From the root of the repository:

```sh
./mvnw -pl data-collector-server -am clean package -DskipTests
docker build -t data-collector data-collector-server
docker build -t data-collector:distroless --target distroless \
  data-collector-server
docker build -t data-collector:debug --target debug data-collector-server
```

`just image` runs the Maven build and builds the regular image as `data-collector:regular`; `just image debug` and
`just image distroless` build the others. [The stack](#the-stack) builds its own, `data-collector:dev`.

Not finished: dc has no published image yet, so you build it yourself, as above. A release publishes the three
variants on Docker Hub as `descoped/data-collector`, for amd64 and arm64, with an SBOM and the provenance of its
build, signed with cosign ([Releasing](https://github.com/descoped/data-collector-project/blob/master/docs/releasing.md)).

| Tags | Variant |
|---|---|
| `X.Y.Z`, `X.Y`, `X`, `latest` | regular |
| `X.Y.Z-distroless`, `X.Y-distroless`, `X-distroless`, `distroless` | distroless |
| `X.Y.Z-debug`, `X.Y-debug`, `X-debug`, `debug` | debug |

The tags `X.Y`, `X` and `latest` move to every release. Each image is signed by its digest, keylessly, with the identity
of the release workflow on GitHub, so every tag of it carries the signature. To verify one:

```sh
repo=https://github.com/descoped/data-collector-project
identity="^$repo/.github/workflows/release.yml@refs/heads/master\$"
cosign verify descoped/data-collector:X.Y.Z \
  --certificate-identity-regexp "$identity" \
  --certificate-oidc-issuer https://token.actions.githubusercontent.com
```

Each image contains:

- a Java runtime of Temurin 27 in `/opt/java`, linked with only the JDK modules that dc and its plug-ins may use;
- glibc, OpenSSL 3, CA certificates and time zones from Google's distroless images of Debian 13, and no package
  manager;
- dc in `/opt/dc`, with every plug-in of the repository ([The plug-ins the image ships](#the-plug-ins-the-image-ships));
- the secret store providers `mounted`, `safe-configuration`, `google-secret-manager` and `aws-secrets-manager`;
- no script: `java` is the container's main process, so it receives the signal that stops the container.

The build pins every base image by its digest. The image also has two commands that run no server: validation of
specification files ([Checking a specification file](#checking-a-specification-file)) and drafting from an API document
([Drafting from an API document](drafts.md#the-command)).

### Folders in the image

The image has these folders:

| Path | Contents | Writable by |
|---|---|---|
| `/opt/dc` | The working directory: the jars, the `java` argument files, the image's defaults and a log configuration that writes JSON. | root only |
| `/opt/dc/plugins` | The folder for third-party plug-ins, empty ([Adding plug-ins](#adding-plug-ins)). | root only |
| `/conf` | The configuration files, a declared volume. | the user `dc` |
| `/certs` | Certificate bundles, a declared volume, read when `data.collector.certs.directory` is `/certs`. | the user `dc` |
| `/var/lib/dc` | The server's data folder and home: its log, the LMDB databases and the dump files of a topic. | the user `dc`, group root |
| `/rawdata` | A folder for a content store's files. No key points to it by default. | the user `dc`, group root |

In `/opt/dc`, `java.args` contains the `java` arguments for the server, `check.args` for the validation of specification
files and `draft.args` for the draft command. This is the image as it ran:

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

### Users, ports and volumes

- **The user.** The server runs as the user `dc`, uid 10001, group 10001. `/var/lib/dc` and `/rawdata` belong to
  `10001:0` and are group-writable, so a container started with another `--user` in group 0 also works.
- **Read-only code.** Everything under `/opt/dc` belongs to root, so the server cannot change the code it runs. Write a
  heap dump or a flight recording to a path under `/var/lib/dc` or `/tmp`.
- **The ports.** It listens on port 9990 (`data.collector.server.port`). Port 9992 is declared for JMX, which is off.
- **No health check.** The image declares none. Your platform calls the [health endpoints](#health) with the token.
- **No volume on `/var/lib/dc`.** Mount one there to keep the host state store and the integrity check's indexes when
  the container is replaced.

### Environment variables

The server reads its configuration keys from files in `/conf`, `DC_` environment variables and system properties ([How a
key is set](configuration.md#how-a-key-is-set)). The image also reads these variables:

| Variable | Set in the image | Purpose |
|---|---|---|
| `JAVA_TOOL_OPTIONS` | no | JVM options and system properties, such as `-Xmx2g`. Every `java` of the image reads it. |
| `JDK_JAVA_OPTIONS` | no | JVM options that only the `java` that starts dc reads. Use it for options that open a port. |
| `LOG4J_LEVEL` | no | The log level: `INFO` when it is not set ([Logs](#logs)). |
| `LOG4J_FILE` | `/var/lib/dc/application.log` | The file the default log configuration writes besides the console. |
| `JAVA_HOME`, `DC_HOME`, `HOME` | `/opt/java`, `/opt/dc`, `/var/lib/dc` | The locations of Java, dc and the server's home. |

A container whose locked memory limit is too small for the secrets client fails with `Cannot lock` ([Secrets in guarded
memory](security.md#secrets-in-guarded-memory) describes the fix).

### Starting

The server needs its token before it starts, since every endpoint requires it. The token is a secret, read from a secret
store, here a file `bearer-token` in a mounted folder ([The server's token](security.md#the-servers-token)):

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

The folder and the file are world-readable, because the container's user, 10001, must read them. On a shared machine,
make them readable by a group instead, and run the container with that group.

At startup, the server performs these steps in order:

1. It reads the configuration, once. A change needs a restart.
2. It loads the plug-ins of `/opt/dc/plugins`. A plug-in that cannot be loaded stops the start.
3. It opens the content store, the second content store that recovery writes with, and the host state store.
4. It creates its services and its endpoints.
5. It reads the token and opens its port. Until then it accepts no requests.

The server has started when the log contains `Server started`. These lines are from a start of the image with its
default configuration:

```text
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

A failed start ends the process with exit code 1. The log ends with the reason, which names a configuration key and
never its value. This example is a plug-in folder with no jar:

```text
Exception in thread "main" io.descoped.dc.api.internal.PluginException: Plug-in 'empty': holds no jar
```

[When a value is wrong](configuration.md#when-a-value-is-wrong) shows the other errors.

### Stopping

`docker stop` sends the TERM signal to `java`, and the server shuts down gracefully in this order:

1. It closes its port. A later request gets no response.
2. It cancels every running task and waits for them, at most `data.collector.worker.stop-timeout` (`PT30S`).
3. It stops writing a topic's dump files, when it writes them, and waits at most a second for that.
4. It stops the integrity checks and waits as long as for the tasks, and then the recoveries, as long again.
5. It closes the content stores, and the host state store, which persists the host limiter's learned limits.

The container then exits with code 143. The three waits add up to three times the value of the key, 90 seconds by
default. Docker kills a container 10 seconds after `docker stop`, so give dc a longer timeout: `docker stop -t 100 dc`,
or `stop_grace_period: 100s` in a compose file. A killed container has not closed its content store, and a topic may
lose its last writes.

A task that a shutdown cancels keeps what it wrote. A later task of the same specification on the same topic
[resumes](../glossary.md#resume) after its last complete [page](../glossary.md#page), and a crawl after its last commit
record ([What the stream guarantees](concepts.md#what-the-stream-guarantees)). The server does not restart the tasks of
an earlier run automatically: you submit them again.

Not finished: the shutdown log ends with `ShutdownHook triggered..` and Undertow's `stopping server`. The logging
library shuts down at the same time as the server, so the server's log events after those lines are not written. The
console then shows `Unable to register Log4j shutdown hook because JVM is shutting down`.

### Diagnostics with the debug image

The JDK's tools run in the container and attach to the server, process 1:

```console
$ docker exec dc jcmd 1 VM.version
1:
OpenJDK 64-Bit Server VM version 27.0.1.1+4
JDK 27.0.1.1
```

```sh
docker exec dc jstack 1
docker exec dc jcmd 1 GC.heap_dump /tmp/dc.hprof
docker cp dc:/tmp/dc.hprof .
```

No image enables remote JMX or a debugger, and only the debug image has the JDK modules that remote JMX needs. Enable
them with `JDK_JAVA_OPTIONS`, which only the `java` that starts dc reads. With `JAVA_TOOL_OPTIONS`, a tool such as
`jcmd` would try to open the same port. These options open JMX on port 9992, on the host machine's localhost only:

```sh
docker run -d --name dc-debug -p 127.0.0.1:9990:9990 -p 127.0.0.1:9992:9992 \
  -e JDK_JAVA_OPTIONS="-Dcom.sun.management.jmxremote.port=9992 \
    -Dcom.sun.management.jmxremote.rmi.port=9992 \
    -Dcom.sun.management.jmxremote.authenticate=false \
    -Dcom.sun.management.jmxremote.ssl=false \
    -Djava.rmi.server.hostname=127.0.0.1" \
  -e DC_data.collector.server.authentication.secrets.provider=mounted \
  -e DC_data.collector.server.authentication.secrets.mounted.directory=/dc-secrets \
  -e DC_data.collector.server.authentication.bearer.secret=bearer-token \
  -v "$PWD/secrets:/dc-secrets:ro" data-collector:debug
```

A tool such as VisualVM then connects to `localhost:9992`. JMX without a password gives anyone who reaches the port full
control of dc, so publish the port on localhost only, and use the debug image only during the investigation.

## The stack

`data-collector-server/compose.yaml` is a complete dc on one machine, for development and for trying dc: the server,
built from the repository, and a Lightpanda browser for crawls that render their pages. The repository's `justfile`
starts it (`just up`), and [Getting started](getting-started.md) walks through it. Its passwords are stored in its
files, so use it on a local machine only.

By default the topics are Avro files in `data-collector-server/local/rawdata`, where you can open them. A setup is a
compose file next to `compose.yaml` that changes the stack. You name setups after `just up`, and you can combine several
(`just up acme postgres`):

| Setup | Changes |
|---|---|
| `acme` | A stand-in for Acme's API, web site and issuer at `api.example.com`, `www.example.com` and `login.example.com`, which the examples use ([`examples/compose/acme`](../../assets/acme/README.md)). |
| `postgres` | The topics in PostgreSQL 18 (database `rawdata`, user and password `dc`), and Adminer on port 8980 to inspect them. |
| `encrypted` | The content of every topic encrypted with the key `local/secrets/content-key`, which `just` creates the first time. |
| `metrics` | Prometheus on port 9090, which scrapes dc's metrics with its token, and Grafana on port 3000. |
| `gcs` | The topics in a bucket of Google Cloud Storage: `GCS_BUCKET=<bucket> just up gcs`, with a service account's key. |
| `s3` | The topics in a bucket of Amazon S3: `S3_BUCKET=<bucket> S3_REGION=<region> just up s3`, with AWS credentials in the shell. |

Each setup's file names its requirements: `compose.gcs.yaml` reads the key from `local/certs/gcs/service-account.json`
(or `GCS_KEY_FILE`), and `compose.s3.yaml` passes on `AWS_ACCESS_KEY_ID`, `AWS_SECRET_ACCESS_KEY` and
`AWS_SESSION_TOKEN`. How the stack works:

- **The image.** `just up` builds the jars and the image `data-collector:dev` each time. `DC_IMAGE` names another
  image to run.
- **Readiness.** `just up` waits until the server's `/health/ready` succeeds with the token. The server starts once the
  browser is healthy.
- **The user.** The server runs as the user who starts it, in group 0, so the files it writes in `local/` belong to that
  user.
- **The token.** `just` creates the token once, as `data-collector-server/local/secrets/bearer-token`, readable by its
  owner only. `just run`, `just tasks`, `just health` and `just stop` send it.
- **Your own configuration.** Keys in `local/conf/application.properties` are added to those of the compose file, whose
  `DC_` variables override the file. `just restart` restarts the server after a change.
- **Certificates.** `local/certs` is mounted as `/certs`, for specifications that use certificate bundles.
- **Stored specifications.** `local/specifications` is mounted as `/specifications`, the folder of the
  [stored specifications](rest-api.md#stored-specifications).
- **Secrets of specifications.** `local/secrets/specs` is mounted as `/secrets`, read-only. A `secret '...'` is a file
  there, read with `data.collector.secrets.provider=mounted` and `data.collector.secrets.mounted.directory=/secrets` in
  `local/conf/application.properties`, and bound to its origins ([Secrets in a
  specification](security.md#secrets-in-a-specification)).
- **The ports.** Every port is published on 127.0.0.1 only. When a port is taken, change it with `DC_PORT`,
  `DC_JMX_PORT`, `ACME_PORT`, `ACME_WWW_PORT`, `ACME_LOGIN_PORT`, `ADMINER_PORT`, `PROMETHEUS_PORT` or `GRAFANA_PORT`
  (`DC_PORT=9991 just up`).
- **JMX.** `DC_IMAGE=data-collector:debug just jmx` restarts the server with remote JMX on port 9992, for VisualVM, on
  the local machine only. Only the debug image has remote JMX.
- **Stopping.** `just down` stops the stack and keeps `local/` and the volumes. `just clean` also removes the volumes
  and `local/rawdata`.
`just logs` follows the server's log, `just check <files>` and `just draft <file>` run the image's commands, and
`just dev` runs the server from the build without Docker, as the image runs it. `just` with no recipe lists every
recipe.

### A crawl through a browser

`examples/compose/crawl` runs dc, two Lightpanda browsers of 5 pages each, a small site, and a container that submits
`crawl.dc`, waits until its task has ended and lists what was collected. Its configuration lists the two browsers and
also writes the topic `demo-site` as files ([A topic as files](#a-topic-as-files)):

```sh
./mvnw -pl data-collector-server -am clean package -DskipTests
cd examples/compose/crawl
mkdir -p secrets && openssl rand -hex 32 > secrets/bearer-token
chmod 755 secrets && chmod 644 secrets/bearer-token
docker compose up --build
```

dc is published on `127.0.0.1:9990` (`DC_PORT` changes the port), and no browser publishes a port.
`docker compose down -v` stops the setup and removes the collected data. [Crawling a site](crawling.md) explains how to
write a crawl.

### A journey through a browser

`examples/compose/journey` runs dc, a Chromium on an internal network, the egress proxy Squid that is the browser's only
route out, a small site to log in to, and a container that runs `journey.dc` once. Start it the same way, in its own
folder. Its configuration encrypts the topic, binds the typed password to the site's origin, and lists that origin in
`data.collector.journey.allowed-origins` ([A journey's network](security.md#a-journeys-network)).

## Storage

dc stores two kinds of data. The topics go to the content store. The server's own state goes under `/var/lib/dc`: the
host state store, the integrity check's indexes and the log.

### The content store

The content store `rawdata` writes the topics through a provider of the rawdata client, which `rawdata.client.provider`
selects:

| Provider | Storage |
|---|---|
| `memory` | The server's memory, lost when it stops. The default. |
| `filesystem` | Avro files in a folder, such as a volume on `/rawdata`. |
| `postgres` | Tables in PostgreSQL. |
| `gcs` | Avro files in a bucket of Google Cloud Storage. |
| `s3` | Avro files in a bucket of Amazon S3. |

The content store `discarding` accepts every write and discards it, for trying a specification. Each provider has its
own keys, and the stack's setups show them in use ([The content store](configuration.md#the-content-store)). The content
can be encrypted ([Encryption of content](security.md#encryption-of-content)).

### A full disk

A task whose content store cannot write fails, and its error reports the cause. No restart is needed: after you free
space, a new task on the topic resumes. Its first write uploads the files that the failed task left on the disk, in
order, and the task continues after its last complete page. While the disk is still full, a new task on the topic fails
the same way.

When `/rawdata` also stores the topics (the provider `filesystem`), their uploads failed as well. The rawdata client
then suspends every upload for 30 seconds (`avro-file.upload.circuit-breaker.open-seconds`): a task during that time
fails with `the store is unavailable: the circuit breaker is open`, and a task after it resumes. In a run whose
`/rawdata` filled up, the task that resumed after space was freed completed, and the topic contained each position once.

### A topic as files

The server can also write each message of one topic as plain files, so you can read the collected data without a rawdata
client. It does so when `data.collector.dump.enabled=true` and `data.collector.dump.topic` names the topic. The files go
to `data.collector.dump.directory`, in the image `/var/lib/dc/storage`: a folder for the topic, a subfolder for each
position, and a file for each part of the message, with a suffix for the content type detected from its bytes.

In a file name, every character of a position or a part other than a letter, a digit, `.`, `-`, `*` and `_` is encoded,
so no name can escape the folder. The setup `acme` writes the topic `acme-orders` this way, or the topic
`ACME_DUMP_TOPIC` names, and [Getting started](getting-started.md#see-what-dc-stored) reads it.

### The host state store

The host limiter sets the concurrency limit and the request rate for each host. The limits it learned for a host, a
[block](../glossary.md#block) of the host, and the units spent from each budget are persisted in the [host state
store](../glossary.md#host-state-store), so they survive a restart. A block that is still active after a start stays
active. [Rate limits per host](limits.md) describes the limiter.

By default, the server persists this state in the store `local`, a database in `_host-limits` under
`data.collector.lmdb.directory`, in the image `/var/lib/dc/lmdb/_host-limits`. No topic can have that name, so no
integrity check removes it. Mount a volume on `/var/lib/dc` to keep it when the container is replaced.

The store is written immediately on a block and when a block is cleared (`DELETE /limits/<host>`). Otherwise it is
written at most once a minute for each host whose state changed, and when the server stops. A crash loses at most the
last minute of learned state, never a block. A failed write is logged with the host's name and counted in the health
section `host-state-store`, and no task fails because of it. `data.collector.limits.hosts-kept` is the maximum number of
hosts it stores.

A store that cannot be opened stops the start. A database that LMDB cannot read, such as one corrupted by a damaged
disk, stops the start with this message, since dc does not recreate a database that may contain an active block:

```text
Exception in thread "main" java.lang.IllegalStateException: The store of host state local cannot be opened:
  _host-limits under data.collector.lmdb.directory is not a database it can read
  (Env.FileInvalidException). Remove that directory to start without what the host limiter learned and without the
  blocks in force
```

If you delete `/var/lib/dc/lmdb/_host-limits`, the server starts. It then relearns each host's limits, and its stored
blocks are lost: wait out the cool-down of a host that blocked dc before you send it tasks again. The integrity check's
indexes next to it are not affected. A folder dc may not write, a full disk or a read-only file system stops the start
with LMDB's own error instead, and the store is intact once you fix that.

## Several instances: `postgres`

Several servers that send to the same hosts from one IP address must put no more load on each host together than one
server would. They do when they share one host state store, `postgres`, in PostgreSQL 18. Each host then has one budget,
and each server holds a lease on a share of it, renewed every `data.collector.limits.lease` (10 seconds by default).
[Rate limits per host](limits.md) describes how the budgets and units are shared.

The image ships the store `postgres` as a plug-in, with the PostgreSQL driver. It is inactive until
`data.collector.limits.store` names it. Configure each server with the same store:
```properties
data.collector.limits.store=postgres
data.collector.limits.postgres.host=db.example.com
data.collector.limits.postgres.database=dc
data.collector.limits.postgres.user=dc
data.collector.limits.postgres.password=dc-limits-password
data.collector.limits.postgres.secrets.provider=mounted
data.collector.limits.postgres.secrets.mounted.directory=/secrets
```

`data.collector.limits.postgres.password` names the secret that contains the password. dc verifies the database's TLS
certificate chain and host name, unless `data.collector.limits.postgres.ssl-mode` specifies otherwise ([The store
`postgres`](configuration.md#the-store-postgres-datacollectorlimitspostgres) lists every key).

At its first start on a database, the store creates its tables, `dc_host_budgets`, `dc_host_leases` and
`dc_host_limits_version`, in `data.collector.limits.postgres.schema` or the user's search path. The user needs `CREATE`
on the schema and `SELECT`, `INSERT`, `UPDATE` and `DELETE` on the tables. A database whose tables have another schema
version stops the start. A start with the store opened logs:

```text
01:43:39.306 [main] INFO  PostgresHostStateStore - The store of host state postgres is open, its tables of version 2
```

Not finished: the store tries to create its tables at every start, so the user needs `CREATE` on the schema at every
start, even when the tables exist. For a user without it, the start fails with
`The store of host state postgres failed (SQL state 42501)`.

A missing required key also stops the start, and the message names the missing keys:

```text
Exception in thread "main" java.lang.IllegalArgumentException: Provider 'postgres' is missing configuration:
  [data.collector.limits.postgres.host, data.collector.limits.postgres.database, data.collector.limits.postgres.user]
```

Synchronize the servers' clocks with NTP, so that they differ by much less than the lease period. Servers that send from
different IP addresses each set `data.collector.limits.egress` to a name for their address, so each address has its own
budget.

**If the database is unreachable**, each server falls back to a safe share for each host, one request at a time, and
logs `The shared store of host state postgres cannot be reached`. An outage never makes dc increase the load on a host.
The store fails its calls immediately for one lease period after it could not reach its database, so no request waits
for a timeout. `/health/ready` still returns `200`, and the section `host-state-store` of `/health` reports the outage.
In a run whose database was stopped for 20 seconds:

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

`fallback` is the number of hosts on their safe share, and `hosts` is `-1` when the store cannot count them. When the
database responds again, the server logs `The shared store of host state postgres is reached again`. `GET /limits` shows
each host's share ([Read the limits](rest-api.md#read-the-limits)).

## Adding plug-ins

A [plug-in](../glossary.md#plug-in) adds a query language, a function or signer provider, a fetcher, a connector, a
content store, a host state store, a processor, an engine observer or an API document reader. The image ships the
plug-ins of this repository, and the server loads third-party plug-ins from one folder.

### The plug-ins the image ships

The image has these plug-ins next to dc's own jars, in `/opt/dc/lib`. They need no configuration key, and each is used
only where you select it:

| Plug-in | Kind | Used when |
|---|---|---|
| `rawdata` | content store | `data.collector.content.store` is `rawdata`, the default. |
| `discarding` | content store | `data.collector.content.store` is `discarding`. |
| `postgres` | host state store | `data.collector.limits.store` is `postgres` ([Several instances](#several-instances-postgres)). |
| `css` | query language | A specification's `uses` line names `css 1`. |
| `browser` | fetcher | A specification's `uses` line names `browser 1` ([The browsers](#the-browsers)). |
| `sharepoint` | connector | A specification's `uses` line names `sharepoint 1` ([Connectors](connectors.md)). |
| `odata`, `openapi` | API document readers | The draft command reads a document ([Drafting](drafts.md)). |

### Adding your own plug-in

At startup, the server loads the plug-ins of the folder `data.collector.plugins.directory`, in the image
`/opt/dc/plugins`:

- Each plug-in is a separate subfolder, with its jar and its libraries. The subfolder's name is the plug-in's name in
  the log. A name that starts with `.` is skipped.
- A jar directly in the folder, a plug-in subfolder with no jar or with a nested folder, or a plug-in that cannot be
  loaded stops the start, and the error names the plug-in. dc starts with all its plug-ins or not at all.
- When the key is not set, or names a folder that does not exist, no plug-in is loaded and the server starts.
- Plug-in names are unique, and no plug-in can use a name that dc already has, including a plug-in the image ships.
- A plug-in requires no dc module except its plug-in API, and only those JDK modules that the image's runtime contains
  ([JDK modules](https://github.com/descoped/data-collector-project/blob/master/docs/developer/sdk.md#jdk-modules)).
- The validation command for specification files and the draft command load the plug-ins the same way.

A plug-in is code that runs with the server's permissions. Install only plug-ins you trust.

Mount your plug-ins on the folder. This example uses the query language `lines` of the repository's plug-in template
(`examples/plugin-template`), whose jar is `dc-lines-<version>.jar`:

```sh
mkdir -p dc-plugins/lines
cp dc-lines-*.jar dc-plugins/lines/
docker run -d --name dc -p 127.0.0.1:9990:9990 \
  -v "$PWD/dc-plugins:/opt/dc/plugins:ro" ... data-collector:dev
```

Or build your own image that contains them:

```dockerfile
FROM descoped/data-collector
COPY dc-lines-*.jar /opt/dc/plugins/lines/
```

A plug-in loaded from the folder produces one log line that lists what it provides:

```text
01:49:59.038 [main] INFO  Plugins - Plug-in lines: query language lines
```

`GET /language` then lists its feature with those of dc and of the plug-ins the image ships:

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

[Writing plug-ins](https://github.com/descoped/data-collector-project/blob/master/docs/developer/plugins.md) explains how to write one.

## The browsers

dc runs no browser in its own image. Each browser runs in a separate container, from its official image pinned by
digest, and dc connects to it over the Chrome DevTools Protocol. Anyone who reaches a browser's DevTools port controls a
browser inside your network, so never publish that port on an address another machine can reach.

### Lightpanda, for the fetcher `browser`

The pages of a crawl or a request with `fetch with browser` are rendered in Lightpanda. [Crawling a
site](crawling.md#script-rendered-pages-the-browser) explains when a page goes through the browser.

```sh
docker network create crawl
docker run -d --name lightpanda --network crawl \
  -e LIGHTPANDA_DISABLE_TELEMETRY=true \
  lightpanda/browser:1.0.7@sha256:7572ed0f6b9e40082bccdc9b7a5d70958f2fb4ab84741419271e1d45919fbc28 \
  /bin/lightpanda serve --host 0.0.0.0 --port 9222 --cdp-max-connections 5 \
  --block-private-networks --advertise-host lightpanda
```

- `--advertise-host` is the host name dc uses to reach the browser, the host of its URL in
  `data.collector.browser.endpoints`. Lightpanda refuses a connection under another name, so each browser is a service
  with its own name.
- `--network crawl` puts the browser on a network where containers reach each other by name. Connect dc's container to
  it too (`docker network connect crawl dc`).
- `--block-private-networks` blocks the pages' requests to private addresses, as dc's address guard does for each
  request of a page. To let dc reach a site on a private network, allow it with `--block-cidrs -<address>/32`, as
  `examples/compose/crawl` does.
- `--cdp-max-connections` is the number of pages the browser renders concurrently, the same number as
  `data.collector.browser.slots-per-endpoint`.
- `LIGHTPANDA_DISABLE_TELEMETRY=true` disables Lightpanda's usage telemetry.

`data.collector.browser.endpoints` then lists the browsers, such as `ws://lightpanda:9222/`
([The browser fetcher and Chromium](configuration.md#the-browser-fetcher-and-chromium)).

### Chromium behind an egress proxy, for journeys

A journey runs a login in Chromium, from the image `chromedp/headless-shell`, unchanged. dc uses each browser once: when
a session ends, dc closes the browser, its process exits, and the platform starts a new one.

```sh
docker run -d --name chromium --network browser --restart always \
  chromedp/headless-shell:159.0.8154.59@sha256:fe9b51771f64909f53ecc9386f2b459ffc671a829f780d8d55ae2b898ab2291f \
  --proxy-server=http://egress:3128 '--proxy-bypass-list=<-loopback>' \
  --force-webrtc-ip-handling-policy=disable_non_proxied_udp \
  --disable-background-networking
```

- **Restart.** Run each browser with `restart: always` in compose, or as a Deployment. More browsers, each an endpoint
  of `data.collector.browser.chromium.endpoints`, allow more concurrent sessions.
- **The network.** Put the browser on a separate network that reaches only the egress proxy (in compose,
  `internal: true`), and publish its port nowhere.
- **The egress proxy.** It is the session's only route out, and dc refuses a session without it
  (`data.collector.browser.chromium.egress-proxy`). `examples/compose/journey/egress/squid.conf` is a configuration for
  such a proxy, for Squid. Start the browser with `--proxy-server` set to the same proxy, so its own traffic and WebRTC
  do not bypass it.
- **The origins and the encryption.** List each journey's origins in `data.collector.journey.allowed-origins`, and
  configure the content store's keys.

[A journey's network](security.md#a-journeys-network) describes what the proxy must block and why each of these settings
is needed.

## Health

The health endpoints report whether the server is running and what it is doing ([The health
report](rest-api.md#the-health-report) lists every field):

- **A liveness probe**, which restarts an unresponsive process, calls `/health/alive`.
- **A readiness probe** calls `/health/ready`, which returns `200` while the server runs and no running task has lost
  its content stream, and `503` otherwise.
- **An ended task** appears in `worker-history` of `GET /health`, newest first, with its `status`. It lists the last 25
  ended tasks, until the server stops.
- **The host state store** is reported in the section `host-state-store` of `GET /health` ([If the database is
  unreachable](#several-instances-postgres)).

Every endpoint requires the token, including the health endpoints. A request without it returns `401`, so your
platform's probe must send the header:

```console
$ curl -s -i http://localhost:9990/health/ready
HTTP/1.1 401 Unauthorized
WWW-Authenticate: Bearer realm="data-collector"
Content-Length: 0

$ curl -s -i -H "Authorization: Bearer $(cat secrets/bearer-token)" \
    http://localhost:9990/health/ready
HTTP/1.1 200 OK
Content-Length: 0
```

`/health/ready` does not check the content store, the host state store or a browser. An unreachable one does not change
its response: the tasks that use it fail, and `GET /health` and the log report it.

## Metrics

`GET /metrics` returns the metrics in the Prometheus text format, and requires the token like every endpoint. Give
Prometheus the token in a file, as the stack's setup `metrics` does with `authorization.credentials_file`
(`data-collector-server/compose/prometheus.yml`). The task and host metrics appear once a task has run. The JVM and
process metrics (`jvm_*`, `process_*`) are also exposed, unless `data.collector.metrics.jvm.disabled=true`.

### Tasks and requests

| Metric | Labels | Measures |
|---|---|---|
| `dc_application_since` | | The server's start time, in epoch milliseconds. |
| `dc_application_uptime` | | The server's uptime, in milliseconds. |
| `dc_worker_started_total` | `specification` | Tasks started. |
| `dc_worker_finished_total` | `specification`, `status` | Tasks ended, by final status. |
| `dc_client_request_started_total` | `location` | Requests to sources started. `location` is the scheme, host and port. |
| `dc_client_request_completed_total` | `location`, `statusCode`, `emptyResponse` | Requests that received a response. |
| `dc_client_request_failure_total` | `location` | Requests that failed. |
| `dc_client_request_retry_total` | `location` | Retries after a failure. |
| `dc_client_request_duration` | `location` | A histogram of request durations, in seconds. |
| `dc_pagination_page_total` | `node` | Pages a feed completed, by the feed's name. |
| `dc_parallel_entry_total` | | Items whose steps started. |

### The content stream

| Metric | Labels | Measures |
|---|---|---|
| `dc_content_stream_buffer_pagination_entry_count_total` | `topic` | Entries buffered. |
| `dc_content_stream_buffer_entry_document_count_total` | `topic` | Documents buffered. |
| `dc_content_stream_pagination_entry_publish_position_count_total` | `topic` | Positions published. |
| `dc_content_stream_pagination_page_publish_count_total` | `topic` | Records written to the topic's page topic. |
| `dc_content_stream_pagination_entry_publish_position_duration` | `topic` | A histogram of publish durations. |
| `dc_content_stream_pagination_page_publish_duration` | `topic` | A histogram of page topic write durations. |

### Hosts

These metrics are reported for each host the tasks share, labelled `host`; the budget metrics also have the label
`window`, such as `1h` or `24h fixed`.

| Metric | Measures |
|---|---|
| `dc_host_limit` | The concurrency limit. |
| `dc_host_in_flight` | The requests in flight. |
| `dc_host_spacing_seconds` | The minimum interval between two request starts. |
| `dc_host_limit_cut_total` | The times the host limiter lowered the concurrency limit. |
| `dc_host_pause_total` | Pauses for `Retry-After`. |
| `dc_host_block_total` | Blocks. |
| `dc_host_retry_refused_total` | Failed requests the limiter did not retry. |
| `dc_host_budget_units` | The units of each budget. |
| `dc_host_budget_left` | The units currently left in each budget. |
| `dc_host_units_spent_total` | The units spent from each budget since the host's gate was created. |
| `dc_host_budget_wait_total` | Requests that waited for budget units. |
| `dc_host_budget_ended_total` | Tasks whose work on a host was ended by a budget (`data.collector.limits.budget-wait`). |

`dc_host_units_spent_total` restarts from 0 when a host that no task used for `data.collector.limits.idle` is dropped,
which `rate()` and `increase()` treat as a counter reset.

After the Acme orders task of [Getting started](getting-started.md#run-it), dc's counters and gauges were:

```console
$ curl -s -H "Authorization: Bearer $DC_TOKEN" "$DC/metrics" | grep '^dc_' \
    | grep -v '_bucket{\|_sum{\|_created{\|dc_application\|duration_count'
dc_client_request_completed_total{emptyResponse="false",location="https://api.example.com",statusCode="200"} 3.0
dc_client_request_started_total{location="https://api.example.com"} 3.0
dc_content_stream_buffer_pagination_entry_count_total{topic="acme-orders"} 12.0
dc_content_stream_pagination_entry_publish_position_count_total{topic="acme-orders"} 12.0
dc_content_stream_pagination_page_publish_count_total{topic="acme-orders"} 5.0
dc_host_in_flight{host="api.example.com"} 0.0
dc_host_limit{host="api.example.com"} 26.0
dc_host_spacing_seconds{host="api.example.com"} 0.0
dc_pagination_page_total{node="orders"} 3.0
dc_parallel_entry_total 12.0
dc_worker_finished_total{specification="AcmeOrders",status="COMPLETED"} 1.0
dc_worker_started_total{specification="AcmeOrders"} 1.0
```

The page topic got 5 records: one when the pass began, one for each of the 3 pages, and one when it ended. No label
contains a URL's path, a query or a header.

## Logs

The server writes its log to the console and to the file `LOG4J_FILE`, in the image `/var/lib/dc/application.log`, each
line with its time, thread, level, logger and message. The file grows as long as the container exists; it is not
rotated.

The default level is `INFO`. `LOG4J_LEVEL` or the system property `log4j2.level` changes it for every logger except the
rawdata client's, which logs at `INFO`. The image also contains a configuration that writes every event to the console
as one line of JSON, with the time in milliseconds and a field `timeZone` of `UTC`, and writes no file:

```sh
docker run \
  -e JAVA_TOOL_OPTIONS=-Dlog4j2.configurationFile=/opt/dc/log4j2-logstash.xml \
  ... data-collector:dev
```

Mount your own log configuration in `/conf` and select it the same way.

No secret, configuration value or credential reaches the log ([Redaction in logs and
responses](security.md#redaction-in-logs-and-responses)). The task setting `debug=true` logs each response a task
fetches, including its document, and `LOG4J_LEVEL=DEBUG` logs the body of each failed response. A document may contain
the source's personal data, so enable these only for data that you may store in a log.

## Integrity check and recovery

A specification that uses `api`, `crawl` and `journey` writes each [position](../glossary.md#position) of a topic once.
The integrity check reads a topic and reports whether a position occurs more than once. Recovery copies a topic with a
duplicate position to a new topic, up to the duplicate. Both run over HTTP, and [Integrity
check](rest-api.md#integrity-check) and [Recovery](rest-api.md#recovery) describe the endpoints and their fields.

Run the integrity check when you must verify that a topic contains each position once: after a crash of the machine or
of the content store, or before a system that requires unique positions reads the topic. Use recovery when the check
found a duplicate in the topic of such a specification.

A [connector](connectors.md) does not have that guarantee: a later pass may write a position again, and the latest
message of a position is the current one. The check reports such a position as a duplicate, which is not a fault.
Recovery would copy the topic only up to the first position written again and lose every later pass. Never recover a
connector's topic.

### Check a topic

`PUT /check-integrity/<topic>` deletes the topic's index if one exists, and reads the topic from its first message,
storing each position and message id in an index under `data.collector.lmdb.directory`. It ends at the topic's last
message, when no message arrives for `data.collector.integrity-check.timeout` (`PT15S` by default), or when
`DELETE /check-integrity/<topic>` stops it. It writes its report to `report` under the index.

Only one check of a topic runs at a time, and a check and a recovery cannot run on the same topic concurrently: the
second request returns `409 Conflict`. This example checks `acme-keyed-orders`, a topic of 12 orders written by the
specification of [Secrets in a specification](security.md#secrets-in-a-specification), in the stack:

```console
$ curl -s -i -X PUT -H "Authorization: Bearer $DC_TOKEN" \
    "$DC/check-integrity/acme-keyed-orders" | head -1
HTTP/1.1 201 Created
$ curl -s -H "Authorization: Bearer $DC_TOKEN" \
    "$DC/check-integrity/acme-keyed-orders"
{
  "topic" : "acme-keyed-orders",
  "status" : "CLOSED",
  "started" : "2026-12-13T12:41:19.704Z",
  "ended" : "2026-12-13T12:41:19.710Z",
  "since" : "0 days, 0 hours, 0 minutes, 0 seconds, 6 millis",
  "firstPosition" : "A-1001",
  "lastPosition" : "A-1012",
  "currentPosition" : "A-1012",
  "checkedPositions" : 12,
  "averageCheckedPositionsPerSecond" : 2000.0,
  "duplicatePositions" : 0,
  "affectedPositions" : 0
}
$ docker exec dc-dc-1 ls -R /var/lib/dc/lmdb/acme-keyed-orders
/var/lib/dc/lmdb/acme-keyed-orders:
data.mdb
lock.mdb
report

/var/lib/dc/lmdb/acme-keyed-orders/report:
01a26f6c-045c-774d-ab75-8111af0b5d1a.json
summary.json
```

The indexes and reports remain until the next check of the same topic removes them. The server keeps the list of checks
and recoveries since its start in memory; after a restart it lists only their folders.

### Recover a topic

`PUT /recovery/<topic>?toTopic=<target>` copies the topic to the target topic, using the index of an integrity check of
the topic, and stops at the duplicate the index identifies. Run the integrity check first: a topic whose index has no
duplicate position is not recovered.

Recovery writes the copy through a second content store with the same configuration and the same encryption keys, so
encrypted content is decrypted and re-encrypted for the target topic. Keep every key configured as long as a topic it
encrypted may be recovered. After the copy, recovery reads the target topic from the last copied message and writes the
messages after it to `report/tail-report.json` under the target's index.

## Checking a specification file

The image has a command that validates specification files as `POST /specifications/validate` does, and runs nothing: no
server, no port, no topic, no connection and no token. It is `java` with the arguments in `/opt/dc/check.args`, so it
also works in the distroless image. The file `broken.dc` in this run contained a specification with no function:

<!-- mistake: syntax.missing -->
```dc
specification Broken "No function" {
  uses api 1
  topic "acme-broken"
}
```

```console
$ docker run --rm \
    -v "$PWD/examples/compose/acme/acme-orders.dc:/spec.dc:ro" \
    -v "$PWD/broken.dc:/broken.dc:ro" \
    --entrypoint java data-collector:dev \
    @/opt/dc/check.args /spec.dc /broken.dc; echo "exit $?"
/spec.dc: valid
/broken.dc: ERROR syntax.missing (specification) [0-13] at /broken.dc:1:1: the specification has no function (get, post, put, delete, feed, crawl, journey, sharepoint), which it must have
exit 1
```

It prints one line for each [diagnostic](../glossary.md#diagnostic), with the file, line and column, or one line that
reports the file as valid. It validates several files in the order given:

| Exit status | Condition |
|---|---|
| `0` | No file has an error. A file with warnings only prints them. |
| `1` | A file has an error. |
| `2` | Invalid invocation: no file named, a file that cannot be read, or a plug-in that cannot be loaded. No file is validated. |
| `3` | Validation crashed on a file: a bug in dc. The files after it are not validated. |

An invalid invocation or a crash prints one line with the cause on standard error:

```console
$ docker run --rm --entrypoint java data-collector:dev \
    @/opt/dc/check.args /nothere.dc; echo "exit $?"
/nothere.dc: no such file
exit 2
```

The command loads the plug-ins the image ships and those of `/opt/dc/plugins`, so mount your own plug-ins there as for
the server. It reads the configuration only for the plug-ins' folder, so it does not verify that the server has a
setting that a specification reads. From a checkout, `just check <files>` runs it in the stack's image. [Checking a
specification](specifications.md#check-a-specification) explains how to read a diagnostic.

Not finished: the command writes its output in the container's character set, ASCII, so a non-ASCII character that a
line quotes from the specification is written as `?`. To keep it, set the encoding before the arguments:
`java -Dstdout.encoding=UTF-8 -Dstderr.encoding=UTF-8 @/opt/dc/check.args ...`.
