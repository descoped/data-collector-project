---
title: "Running dc"
description: >-
  Run the image, keep its storage, run several servers, add plug-ins and browsers, watch health and metrics, and
  check a topic.
order: 10
---

# Running dc

This guide is for people who run the dc server, for themselves or for others. It covers the image, where dc keeps
what it collects, several servers that share hosts, plug-ins, the browsers, health, metrics and logs, and the
integrity check and recovery of a topic. [Configuration](configuration.md) has every key it names, and
[Security](security.md) what dc protects and why.

The answers on this page come from the image built from the repository, tagged `data-collector:dev`, or from the
stack with the Acme stand-in ([How the examples were run](getting-started.md#how-the-examples-were-run)).

## The parts of a running dc

dc is one process, the server. It takes [specifications](../glossary.md#specification) over HTTP and runs each as a
[task](../glossary.md#task), which writes what it collects to a [topic](../glossary.md#topic). Around the server are
the parts the configuration chooses:

| Part | What it is | Where it is |
|---|---|---|
| Content store | Where the topics are written. | `rawdata` by default, through a provider: memory, files, PostgreSQL, Google Cloud Storage or Amazon S3. |
| Store of host state | What the [host limiter](../glossary.md#host-limiter) learned of each host, and the blocks in force. | `local`, in the server's data folder, or `postgres` for several servers. |
| Secret store | Where the server's token, the content keys and the secrets of specifications are read. | Mounted files, Google Secret Manager or AWS Secrets Manager. |
| Browsers | Lightpanda for the fetcher `browser`, and Chromium behind an egress proxy for journeys. | Containers of their own, never in dc's image. |
| Plug-ins | Query languages, fetchers, connectors, stores and more. | dc's own in the image; others in `/opt/dc/plugins`. |

```mermaid
flowchart LR
    accTitle: The parts around a running dc server
    accDescr: A client calls the dc server with its token. The server sends requests to sources, drives Lightpanda and Chromium, writes to the content store and the store of host state, and reads the secret store. Prometheus reads its metrics.
    client[Client] -->|HTTP with the token| dc[dc server]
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

As it comes, the server keeps its topics in memory, and they are gone when it stops. That is for trying dc.
[Storage](#storage) tells how to keep them.

## The image

dc is built as an image in three variants of the same server, each for Linux on amd64 and arm64:

| Variant | Target | What it is for |
|---|---|---|
| regular | `regular`, the default | A shell and the tools of busybox (`sh`, `ls`, `ps`, `wget`, `top`, `vi`), for looking around in a container. |
| distroless | `distroless` | No shell and no program but `java`. For production. |
| debug | `debug` | The regular image with the JDK's tools for diagnostics, JFR, heap dumps, remote JMX and a debugger. |

The image is made from what Maven has built. From the root of the repository:

```sh
./mvnw -pl data-collector-server -am clean package -DskipTests
docker build -t data-collector data-collector-server
docker build -t data-collector:distroless --target distroless \
  data-collector-server
docker build -t data-collector:debug --target debug data-collector-server
```

`just image` does the Maven build and builds the regular image as `data-collector:regular`; `just image debug` and
`just image distroless` build the others. [The stack](#the-stack) builds its own, `data-collector:dev`.

Not finished: dc has no published image yet, so you build it yourself, as above. A release publishes the three
variants on Docker Hub as `descoped/data-collector`, for amd64 and arm64, with an SBOM and the provenance of its
build, signed with cosign ([Releasing](../releasing.md)).

| Tags | Variant |
|---|---|
| `X.Y.Z`, `X.Y`, `X`, `latest` | regular |
| `X.Y.Z-distroless`, `X.Y-distroless`, `X-distroless`, `distroless` | distroless |
| `X.Y.Z-debug`, `X.Y-debug`, `X-debug`, `debug` | debug |

The tags `X.Y`, `X` and `latest` move to every release. Each image is signed by its digest, keylessly, by the
identity of the release workflow on GitHub, so every tag of it carries the signature. To check one:

```sh
repo=https://github.com/descoped/data-collector-project
identity="^$repo/.github/workflows/release.yml@refs/heads/master\$"
cosign verify descoped/data-collector:X.Y.Z \
  --certificate-identity-regexp "$identity" \
  --certificate-oidc-issuer https://token.actions.githubusercontent.com
```

Each image holds:

- a Java runtime of Temurin 27 in `/opt/java`, linked with only the parts of Java that dc and its plug-ins may use;
- glibc, OpenSSL 3, CA certificates and time zones from Google's distroless images of Debian 13, and no package
  manager;
- dc in `/opt/dc`, with every plug-in of the repository beside it
  ([The plug-ins the image ships](#the-plug-ins-the-image-ships));
- the secret store providers `mounted`, `safe-configuration`, `google-secret-manager` and `aws-secrets-manager`;
- no script: `java` is the process of the container, so the signal that stops the container reaches it.

Every image the build starts from is named by its digest. The image also has two commands that run no server: the
check of specification files ([Checking a specification file](#checking-a-specification-file)) and the draft from an
API document ([Drafting from an API document](drafts.md#the-command)).

### What is where

These are the folders of the image:

| Path | What it holds | Who can write it |
|---|---|---|
| `/opt/dc` | The working directory: the jars, the arguments of `java`, the image's defaults and a log configuration that writes JSON. | root only |
| `/opt/dc/plugins` | The folder of the plug-ins of others, empty ([Adding plug-ins](#adding-plug-ins)). | root only |
| `/conf` | The configuration files, a declared volume. | the user `dc` |
| `/certs` | Certificate bundles, a declared volume, read when `data.collector.certs.directory` is `/certs`. | the user `dc` |
| `/var/lib/dc` | The server's data folder and home: its log, the LMDB databases and the files of a topic. | the user `dc`, group root |
| `/rawdata` | A folder for the files of a content store. No key points at it by default. | the user `dc`, group root |

In `/opt/dc`, `java.args` holds the arguments of `java` for the server, `check.args` for the check of specification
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

### How it runs

- **The user.** The server runs as the user `dc`, uid 10001, group 10001. `/var/lib/dc` and `/rawdata` belong to
  `10001:0` and the group can write them, so a container started with another `--user` in group 0 runs as well.
- **Read-only code.** Everything under `/opt/dc` belongs to root, so the server cannot change what it runs. Give a
  heap dump or a flight recording a path under `/var/lib/dc` or `/tmp`.
- **The ports.** It listens on port 9990 (`data.collector.server.port`). Port 9992 is declared for JMX, which is off.
- **No health check.** The image declares none. Whoever runs it asks the [health endpoints](#health) with the token.
- **No volume on `/var/lib/dc`.** Mount one there to keep the store of host state and the integrity check's indexes
  when the container is replaced.

### Variables of the image

The server reads its configuration keys from files in `/conf`, `DC_` variables and system properties
([How a key is set](configuration.md#how-a-key-is-set)). The image also reads these variables:

| Variable | Set in the image | What it does |
|---|---|---|
| `JAVA_TOOL_OPTIONS` | no | Options of the JVM and system properties, such as `-Xmx2g`. Every `java` of the image reads it. |
| `JDK_JAVA_OPTIONS` | no | Options of the JVM that only the `java` that starts dc reads. Use it for options that open a port. |
| `LOG4J_LEVEL` | no | The level of the log: `INFO` when it is not set ([Logs](#logs)). |
| `LOG4J_FILE` | `/var/lib/dc/application.log` | The file the default log configuration writes besides the console. |
| `JAVA_HOME`, `DC_HOME`, `HOME` | `/opt/java`, `/opt/dc`, `/var/lib/dc` | Where Java, dc and the server's home are. |

A container whose limit of locked memory is too small for the secrets client fails with `Cannot lock`
([Secrets in guarded memory](security.md#secrets-in-guarded-memory) tells what to do).

### Starting

The server needs its token before it starts, since every endpoint requires it. The token is a secret, read with a
secret store, here a file `bearer-token` in a mounted folder ([The server's token](security.md#the-servers-token)):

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

The folder and the file are readable by all, because the container's user, 10001, must read them. Where others share
the machine, give them a group the container runs with instead.

The server does this when it starts, in this order:

1. It reads the configuration, once. A change needs a new start.
2. It loads the plug-ins of `/opt/dc/plugins`. One that cannot be loaded stops the start.
3. It opens the content store, the second content store that recovery writes with, and the store of host state.
4. It makes its services and its endpoints.
5. It reads the token and opens its port. Until then no request is answered.

The server has started when the log says `Server started`. These are lines of a start of the image as it comes:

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

A start that fails ends the process with exit code 1, and the log ends with the reason, which names a key and never
its value. A plug-in folder that held no jar:

```text
Exception in thread "main" io.descoped.dc.api.internal.PluginException: Plug-in 'empty': holds no jar
```

[When a value is wrong](configuration.md#when-a-value-is-wrong) shows the other kinds.

### Stopping

`docker stop` sends the signal TERM to `java`, and the server stops in this order:

1. It closes its port. A request after this gets no answer.
2. It cancels every running task and waits for them, at most `data.collector.worker.stop-timeout` (`PT30S`).
3. It stops writing the files of a topic, when it writes them, and waits at most a second for that.
4. It stops the integrity checks and waits as long as for the tasks, and then the recoveries, as long again.
5. It closes the content stores, and the store of host state, which writes what the host limiter learned.

The container then ends with exit code 143. The three waits add up to three times the key, 90 seconds by default.
Docker ends a container by force 10 seconds after `docker stop`, so give dc longer: `docker stop -t 100 dc`, or
`stop_grace_period: 100s` in a compose file. A container ended by force has not closed its content store, and a topic
may lose what was written last.

A task that a stop cancels keeps what it wrote. A later task of the same specification on the same topic
[resumes](../glossary.md#resume) after its last complete [page](../glossary.md#page), and a crawl after its last commit
record ([What the stream guarantees](concepts.md#what-the-stream-guarantees)). The server does not start the tasks of
an earlier run again by itself: whoever runs dc submits them again.

Not finished: the log of a stop ends with `ShutdownHook triggered..` and Undertow's `stopping server`. The logging
library stops itself at the same time as the server, so what the server does after those lines is not written. The
console then shows `Unable to register Log4j shutdown hook because JVM is shutting down`.

### Diagnostics with the debug image

The tools of the JDK run in the container and attach to the server, the process with the number 1:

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

No image turns on remote JMX or a debugger, and only the debug image has the parts of Java that remote JMX needs. Turn
them on with `JDK_JAVA_OPTIONS`, which only the `java` that starts dc reads: in `JAVA_TOOL_OPTIONS`, a tool such as
`jcmd` would try to open the same port. These options open JMX on port 9992, on localhost of the machine only:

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

A tool such as VisualVM then connects to `localhost:9992`. JMX without a password gives anyone who reaches the port
the whole of dc, so publish the port on localhost only, and use the debug image only for as long as the
investigation takes.

## The stack

`data-collector-server/compose.yaml` is a whole dc on one machine, for development and for trying dc: the server,
built from the repository, and a Lightpanda browser for crawls that render their pages. The repository's `justfile`
starts it (`just up`), and [Getting started](getting-started.md) walks through it. Its passwords are written in its
files, so it is for one machine and nothing else.

By default the topics are Avro files in `data-collector-server/local/rawdata`, where they can be opened. A setup is a
file next to `compose.yaml` that changes the stack. Setups are named after `just up`, and several go together
(`just up acme postgres`):

| Setup | What it changes |
|---|---|
| `acme` | A stand-in for the made-up Acme API at `https://api.example.com`, which the documentation's examples collect from ([`examples/compose/acme`](../../examples/compose/acme/README.md)). |
| `postgres` | The topics in PostgreSQL 18 (database `rawdata`, user and password `dc`), and Adminer on port 8980 to look at them. |
| `encrypted` | The content of every topic encrypted with the key `local/secrets/content-key`, which `just` makes the first time. |
| `metrics` | Prometheus on port 9090, which reads dc's metrics with its token, and Grafana on port 3000. |
| `gcs` | The topics in a bucket of Google Cloud Storage: `GCS_BUCKET=<bucket> just up gcs`, with a service account's key. |
| `s3` | The topics in a bucket of Amazon S3: `S3_BUCKET=<bucket> S3_REGION=<region> just up s3`, with AWS credentials in the shell. |

Each setup's file names what it needs: `compose.gcs.yaml` reads the key from `local/certs/gcs/service-account.json`
(or `GCS_KEY_FILE`), and `compose.s3.yaml` passes on `AWS_ACCESS_KEY_ID`, `AWS_SECRET_ACCESS_KEY` and
`AWS_SESSION_TOKEN`. How the stack works:

- **The image.** `just up` builds the jars and the image `data-collector:dev` each time. `DC_IMAGE` names another
  image to run.
- **Ready.** `just up` waits until the server answers `/health/ready` with the token. The server starts once the
  browser is healthy.
- **The user.** The server runs as the user who starts it, in group 0, so what it writes in `local/` is that user's.
- **The token.** `just` makes the token once, as `data-collector-server/local/secrets/bearer-token`, readable by its
  owner only. `just run`, `just tasks`, `just health` and `just stop` send it.
- **Configuration of your own.** Keys in `local/conf/application.properties` are added to those of the compose file,
  whose `DC_` variables win over the file. `just restart` restarts the server after a change.
- **Certificates.** `local/certs` is mounted as `/certs`, for specifications that use certificate bundles.
- **Secrets of specifications.** `local/secrets/specs` is mounted as `/secrets`, read-only. A `secret '...'` is a file
  there, read with `data.collector.secrets.provider=mounted` and `data.collector.secrets.mounted.directory=/secrets`
  in `local/conf/application.properties`, and bound to its origins
  ([Secrets in a specification](security.md#secrets-in-a-specification)).
- **The ports.** Every port is published on 127.0.0.1 only. `DC_PORT`, `DC_JMX_PORT`, `ACME_PORT`, `ADMINER_PORT`,
  `PROMETHEUS_PORT` and `GRAFANA_PORT` move one that is taken (`DC_PORT=9991 just up`).
- **JMX.** `DC_IMAGE=data-collector:debug just jmx` restarts the server with remote JMX on port 9992, for VisualVM, on
  this machine only. Only the debug image has remote JMX.
- **Stopping.** `just down` stops the stack and keeps `local/` and the volumes. `just clean` removes the volumes and
  `local/rawdata` too.

`just logs` follows the server's log, `just check <files>` and `just draft <file>` run the image's commands, and
`just dev` runs the server from the build without Docker, as the image runs it. `just` with no recipe lists every
recipe.

### A crawl through a browser

`examples/compose/crawl` runs dc, two Lightpanda browsers of 5 pages each and a small site, and a container that
submits `crawl.dc`, waits until its task has ended and lists what was collected. Its configuration names the two
browsers and writes the topic `demo-site` as files too ([A topic as files](#a-topic-as-files)):

```sh
./mvnw -pl data-collector-server -am clean package -DskipTests
cd examples/compose/crawl
mkdir -p secrets && openssl rand -hex 32 > secrets/bearer-token
chmod 755 secrets && chmod 644 secrets/bearer-token
docker compose up --build
```

dc is published on `127.0.0.1:9990` (`DC_PORT` moves it), and no browser publishes a port. `docker compose down -v`
stops the setup and removes what was collected. [Crawling a site](crawling.md) tells how a crawl is written.

### A journey through a browser

`examples/compose/journey` runs dc, a Chromium on an internal network, the egress proxy Squid that is the browser's
only way out, a small site to log in to, and a container that runs `journey.dc` once. It is started the same way, in
its own folder. Its configuration encrypts the topic, binds the typed password to the site's origin, and lists that
origin in `data.collector.journey.allowed-origins` ([A journey's network](security.md#a-journeys-network)).

## Storage

dc keeps two kinds of data. The topics go to the content store. The server's own state goes under `/var/lib/dc`: the
store of host state, the integrity check's indexes and the log.

### The content store

The content store `rawdata` writes the topics through a provider of the rawdata client, which
`rawdata.client.provider` names:

| Provider | Where the topics are |
|---|---|
| `memory` | In the server's memory, gone when it stops. The default. |
| `filesystem` | Avro files in a folder, such as a volume on `/rawdata`. |
| `postgres` | Tables in PostgreSQL. |
| `gcs` | Avro files in a bucket of Google Cloud Storage. |
| `s3` | Avro files in a bucket of Amazon S3. |

The content store `discarding` takes every write and keeps nothing, for trying a specification. Each provider has keys
of its own, and the stack's setups show them in use
([The content store](configuration.md#the-content-store)). The content can be encrypted
([Encryption of content](security.md#encryption-of-content)).

### A full disk

A task whose content store cannot write fails, and says why. No restart is needed: once there is room, a new task on
the topic goes on. Its first write uploads what the failed task left on the disk, in order, and the task resumes
after its last complete page. While the disk is still full, a new task on the topic fails the same way.

When `/rawdata` holds the topics too (the provider `filesystem`), their uploads failed as well. The rawdata client
then holds every upload back for 30 seconds (`avro-file.upload.circuit-breaker.open-seconds`): a task in that time
fails with `the store is unavailable: the circuit breaker is open`, and one after it goes on. In a run whose
`/rawdata` filled up, the task that went on after room was made completed, and the topic held each position once.

### A topic as files

The server can also write each message of one topic as plain files, for reading what was collected without a rawdata
client. It does so when `data.collector.dump.enabled=true` and `data.collector.dump.topic` names the topic. The files
go to `data.collector.dump.directory`, in the image `/var/lib/dc/storage`: a folder for the topic, a folder in it for
each position, and a file for each part of the message, with a suffix for the kind of content its bytes show.

A character of a position or a part other than a letter, a digit, `.`, `-`, `*` and `_` is encoded in the file name,
so no name leaves the folder. The setup `acme` writes the topic `acme-orders` this way, and
[Getting started](getting-started.md#see-what-dc-stored) reads it.

### The store of host state

The host limiter decides how many requests go to each host at once, and how fast. What it learned of a host, a
[block](../glossary.md#block) of the host, and what was spent of each budget are kept in the
[store of host state](../glossary.md#store-of-host-state), so they outlive a restart. A block still in force after a
start holds. [Being gentle with hosts](limits.md) tells what the limiter does.

As it comes, the server keeps this state in the store `local`, a database in `_host-limits` under
`data.collector.lmdb.directory`, in the image `/var/lib/dc/lmdb/_host-limits`. No topic can have that name, so no
integrity check removes it. Mount a volume on `/var/lib/dc` to keep it when the container is replaced.

The store is written at once on a block and when a block is cleared (`DELETE /limits/<host>`). Otherwise it is
written at most once a minute for each host whose state changed, and when the server stops. A crash loses at most the
last minute of what was learned, never a block. A write that fails is logged with the host's name and counted in the
health section `host-state-store`, and no task fails for it. `data.collector.limits.hosts-kept` is the most hosts it
keeps.

A store that cannot be opened stops the start. A database that LMDB cannot read, as a damaged disk can leave it,
stops the start with this message, since dc does not make anew what may hold a block in force:

```text
Exception in thread "main" java.lang.IllegalStateException: The store of host state local cannot be opened:
  _host-limits under data.collector.lmdb.directory is not a database it can read
  (Env.FileInvalidException). Remove that directory to start without what the host limiter learned and without the
  blocks in force
```

Removing `/var/lib/dc/lmdb/_host-limits` lets the server start. It then learns each host anew, and a block it had
kept is gone: wait out the cool-down of a host that blocked dc before you send it tasks again. The integrity check's
indexes beside it are not touched. A folder dc may not write, a full disk or a read-only file system stops the start
with LMDB's own error instead, and the store is whole once that is mended.

## Several instances: `postgres`

Several servers that send to the same hosts from one address must press each host no harder together than one server
would. They do when they share one store of host state, `postgres`, in PostgreSQL 18. Each host then has one budget,
and each server holds a lease on a share of it, renewed every `data.collector.limits.lease` (10 seconds by default).
[Being gentle with hosts](limits.md) tells how the budgets and units are shared.

The store `postgres` is a plug-in that the image ships, with the PostgreSQL driver. It does nothing until
`data.collector.limits.store` names it. Give each server the same store:

```properties
data.collector.limits.store=postgres
data.collector.limits.postgres.host=db.example.com
data.collector.limits.postgres.database=dc
data.collector.limits.postgres.user=dc
data.collector.limits.postgres.password=dc-limits-password
data.collector.limits.postgres.secrets.provider=mounted
data.collector.limits.postgres.secrets.mounted.directory=/secrets
```

`data.collector.limits.postgres.password` names the secret that holds the password. TLS to the database is verified,
the chain and the host name, unless `data.collector.limits.postgres.ssl-mode` says otherwise
([The store `postgres`](configuration.md#the-store-postgres-datacollectorlimitspostgres) has every key).

At its first start on a database the store makes its tables, `dc_host_budgets`, `dc_host_leases` and
`dc_host_limits_version`, in `data.collector.limits.postgres.schema` or the user's search path. The user needs
`CREATE` on the schema and `SELECT`, `INSERT`, `UPDATE` and `DELETE` on the tables. A database whose tables are of
another version stops the start. A start with the store opened logs:

```text
01:43:39.306 [main] INFO  PostgresHostStateStore - The store of host state postgres is open, its tables of version 2
```

Not finished: the store asks to make its tables at every start, so the user needs `CREATE` on the schema at every
start, also when the tables are there. A user without it stops the start with `The store of host state postgres
failed (SQL state 42501)`.

A required key that is missing stops the start too, naming the keys:

```text
Exception in thread "main" java.lang.IllegalArgumentException: Provider 'postgres' is missing configuration:
  [data.collector.limits.postgres.host, data.collector.limits.postgres.database, data.collector.limits.postgres.user]
```

Keep the clocks of the servers in step with NTP, with a difference well under the lease period. Servers that send
from different addresses each set `data.collector.limits.egress` to the name of theirs, so each address has a budget
of its own.

**When the database is away**, each host of a server falls to a safe share, one request at once, and the server logs
`The shared store of host state postgres cannot be reached`. An outage never makes dc press harder. The store refuses
its calls at once for one lease period after it could not reach its database, so no request waits for a timeout.
`/health/ready` still answers `200`, and the section `host-state-store` of `/health` tells it. In a run whose database
was stopped for 20 seconds:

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

`fallback` is the number of hosts in their safe share, and `hosts` is `-1` when the store cannot count them. When the
database answers again, the server logs `The shared store of host state postgres is reached again`.
`GET /limits` shows each host's share ([Read the limits](rest-api.md#read-the-limits)).

## Adding plug-ins

A [plug-in](../glossary.md#plug-in) adds a query language, a provider of functions or signers, a fetcher, a
connector, a content store, a store of host state, a processor, an engine observer or a reader of API documents. The
image ships the plug-ins of this repository, and the server loads those of others from one folder.

### The plug-ins the image ships

The image has these plug-ins beside dc's own jars, in `/opt/dc/lib`. They need no key, and each is used only where it
is chosen:

| Plug-in | Kind | Used when |
|---|---|---|
| `rawdata` | content store | `data.collector.content.store` is `rawdata`, the default. |
| `discarding` | content store | `data.collector.content.store` is `discarding`. |
| `postgres` | store of host state | `data.collector.limits.store` is `postgres` ([Several instances](#several-instances-postgres)). |
| `css` | query language | A specification's `uses` line names `css 1`. |
| `browser` | fetcher | A specification's `uses` line names `browser 1` ([The browsers](#the-browsers)). |
| `sharepoint` | connector | A specification's `uses` line names `sharepoint 1` ([Connectors](connectors.md)). |
| `odata`, `openapi` | readers of API documents | The draft command reads a document ([Drafting](drafts.md)). |

### Adding one of your own

The server loads the plug-ins of the folder `data.collector.plugins.directory`, in the image `/opt/dc/plugins`, when it
starts:

- Each plug-in is a folder of its own in that folder, with its jar and the libraries it brings. The name of the folder
  is the plug-in's name in the log. A name that starts with `.` is passed over.
- A jar directly in the folder, a plug-in's folder with no jar or with a folder in it, or a plug-in that cannot be
  loaded stops the start, naming the plug-in. dc starts with all its plug-ins or not at all.
- When the key is not set, or names a folder that is not there, no plug-in is loaded and the start goes on.
- No two plug-ins give the same name, and no plug-in takes a name dc has, one the image ships included.
- A plug-in requires no module of dc but its plug-in API, and of Java only the modules the image's runtime holds
  ([The modules of the JDK](../developer/sdk.md#the-modules-of-the-jdk)).
- The check of specification files and the draft command load the plug-ins the same way.

A plug-in is code that runs with the server's rights. Install only plug-ins you trust.

Mount the plug-ins on the folder. Here the plug-in is the query language `lines` of the repository's plug-in template
(`examples/plugin-template`), whose jar is `dc-lines-<version>.jar`:

```sh
mkdir -p dc-plugins/lines
cp dc-lines-*.jar dc-plugins/lines/
docker run -d --name dc -p 127.0.0.1:9990:9990 \
  -v "$PWD/dc-plugins:/opt/dc/plugins:ro" ... data-collector:dev
```

Or build an image of your own that holds them:

```dockerfile
FROM descoped/data-collector
COPY dc-lines-*.jar /opt/dc/plugins/lines/
```

A plug-in loaded from the folder is one line of the log, with what it gives:

```text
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

[Writing plug-ins](../developer/plugins.md) tells how to write one.

## The browsers

dc runs no browser in its own image. Each browser runs in a container of its own, from its official image pinned by
its digest, and dc talks to it over the Chrome DevTools Protocol. Whoever reaches a browser's DevTools port drives a
browser inside your network, so publish that port on no address another machine can reach.

### Lightpanda, for the fetcher `browser`

A crawl or a request that says `fetch with browser` has its pages rendered in Lightpanda.
[Crawling a site](crawling.md#pages-made-by-scripts-the-browser) tells when a page goes through the browser.

```sh
docker network create crawl
docker run -d --name lightpanda --network crawl \
  -e LIGHTPANDA_DISABLE_TELEMETRY=true \
  lightpanda/browser:1.0.7@sha256:7572ed0f6b9e40082bccdc9b7a5d70958f2fb4ab84741419271e1d45919fbc28 \
  /bin/lightpanda serve --host 0.0.0.0 --port 9222 --cdp-max-connections 5 \
  --block-private-networks --advertise-host lightpanda
```

- `--advertise-host` is the name dc reaches the browser by, the host of its URL in `data.collector.browser.endpoints`.
  Lightpanda refuses a connection under another name, so each browser is a service with a name of its own.
- `--network crawl` puts the browser on a network where containers reach each other by name. Put dc's container there
  too (`docker network connect crawl dc`).
- `--block-private-networks` keeps the pages from private addresses, as dc's address guard does for each request of a
  page. A site on a private network that dc may reach is let through with `--block-cidrs -<address>/32`, as
  `examples/compose/crawl` does.
- `--cdp-max-connections` is the pages the browser renders at once, the same number as
  `data.collector.browser.slots-per-endpoint`.
- `LIGHTPANDA_DISABLE_TELEMETRY=true` stops Lightpanda from sending usage data.

`data.collector.browser.endpoints` then lists the browsers, such as `ws://lightpanda:9222/`
([The browser fetcher and Chromium](configuration.md#the-browser-fetcher-and-chromium)).

### Chromium behind an egress proxy, for journeys

A journey runs a login in Chromium, from the image `chromedp/headless-shell`, unchanged. dc uses each browser once:
when a session ends it closes the browser, whose process ends, and the platform starts a fresh one.

```sh
docker run -d --name chromium --network browser --restart always \
  chromedp/headless-shell:159.0.8154.59@sha256:fe9b51771f64909f53ecc9386f2b459ffc671a829f780d8d55ae2b898ab2291f \
  --proxy-server=http://egress:3128 '--proxy-bypass-list=<-loopback>' \
  --force-webrtc-ip-handling-policy=disable_non_proxied_udp \
  --disable-background-networking
```

- **Restart.** Run each browser with `restart: always` in compose, or as a Deployment. More browsers, each an endpoint
  of `data.collector.browser.chromium.endpoints`, take more sessions at once.
- **The network.** Put the browser on a network of its own that reaches nothing but the egress proxy (in compose,
  `internal: true`), and publish its port nowhere.
- **The egress proxy.** It is the session's only way out, and dc refuses a session without it
  (`data.collector.browser.chromium.egress-proxy`). `examples/compose/journey/egress/squid.conf` is such a proxy, for
  Squid. Start the browser with `--proxy-server` of the same proxy, so its own traffic and WebRTC do not go around it.
- **The origins and the encryption.** List the origins of each journey in `data.collector.journey.allowed-origins`,
  and give the content store its keys.

[A journey's network](security.md#a-journeys-network) tells what the proxy must refuse and why each of these is
needed.

## Health

The server answers these endpoints:

| Endpoint | Answer | What it says |
|---|---|---|
| `/ping` | `200`, no body | The process answers HTTP. |
| `/health/alive` | `200`, no body | The same. |
| `/health/ready` | `200` or `503`, no body | `200` while the server runs and no running task has lost its content stream. |
| `/health` | `200`, JSON | The server's status, its tasks, its modules, the host limiter's hosts and the store of host state. |
| `/metrics/-/healthy` | `200`, text | The metrics exporter answers. |

Every endpoint requires the token, the health endpoints too. A request without it is answered `401`, so a probe of a
platform sends the header:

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

`/health/ready` asks no content store, no store of host state and no browser. One that is away does not change its
answer: the tasks that use it fail, and `/health` and the log say so.

`/health` takes the parameters `config`, `contexts`, `runtime` and `threads`, or `all`, to add the keys of the
configuration (each value `****`), the endpoints, the runtime and the threads. A server that has run no task yet, with
the list `modules` left out here:

```json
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

A liveness probe asks `/health/alive`, and a readiness probe `/health/ready`. A task's end is seen in
`worker-history` of `/health`, newest first, with its `status`. It keeps the 25 tasks that ended last, until the
server stops. [Health](rest-api.md#health) has every field.

## Metrics

`GET /metrics` answers the metrics in the text format of Prometheus, with the token as every endpoint. Give
Prometheus the token in a file, as the stack's setup `metrics` does with `authorization.credentials_file`
(`data-collector-server/compose/prometheus.yml`). The metrics of tasks and hosts appear once a task has run. The
JVM's and the process's (`jvm_*`, `process_*`) are there too, unless `data.collector.metrics.jvm.disabled=true`.

### Tasks and requests

| Metric | Labels | What it counts |
|---|---|---|
| `dc_application_since` | | When the server started, in epoch milliseconds. |
| `dc_application_uptime` | | How long it has run, in milliseconds. |
| `dc_worker_started_total` | `specification` | Tasks started. |
| `dc_worker_finished_total` | `specification`, `status` | Tasks ended, by how they ended. |
| `dc_client_request_started_total` | `location` | Requests to sources started. `location` is the scheme, host and port. |
| `dc_client_request_completed_total` | `location`, `statusCode`, `emptyResponse` | Requests answered. |
| `dc_client_request_failure_total` | `location` | Requests that failed. |
| `dc_client_request_retry_total` | `location` | Requests tried again after a failure. |
| `dc_client_request_duration` | `location` | A histogram of how long a request took, in seconds. |
| `dc_pagination_page_total` | `node` | Pages a feed completed, by the feed's name. |
| `dc_parallel_entry_total` | | Items whose steps started. |

### The content stream

| Metric | Labels | What it counts |
|---|---|---|
| `dc_content_stream_buffer_pagination_entry_count_total` | `topic` | Entries buffered. |
| `dc_content_stream_buffer_entry_document_count_total` | `topic` | Documents buffered. |
| `dc_content_stream_pagination_entry_publish_position_count_total` | `topic` | Positions published. |
| `dc_content_stream_pagination_page_publish_count_total` | `topic` | Records written to the topic's page topic. |
| `dc_content_stream_pagination_entry_publish_position_duration` | `topic` | A histogram of how long a publish took. |
| `dc_content_stream_pagination_page_publish_duration` | `topic` | A histogram of how long a page topic's write took. |

### Hosts

These metrics are for each host the tasks share, labelled `host`; the budgets' also `window`, such as `1h` or
`24h fixed`.

| Metric | What it counts |
|---|---|
| `dc_host_limit` | The most requests at once. |
| `dc_host_in_flight` | The requests in flight. |
| `dc_host_spacing_seconds` | The time between two starts. |
| `dc_host_limit_cut_total` | The host limiter's cuts of the most at once. |
| `dc_host_pause_total` | Pauses for `Retry-After`. |
| `dc_host_block_total` | Blocks. |
| `dc_host_retry_refused_total` | Failed requests the limiter did not try again. |
| `dc_host_budget_units` | The units of each budget. |
| `dc_host_budget_left` | What is left of each budget now. |
| `dc_host_units_spent_total` | The units spent of each budget, since the host's gate was made. |
| `dc_host_budget_wait_total` | Requests that waited for the units of a budget. |
| `dc_host_budget_ended_total` | Tasks whose work on a host a budget ended (`data.collector.limits.budget-wait`). |

`dc_host_units_spent_total` starts again from 0 when a host no task used for `data.collector.limits.idle` is dropped,
which `rate()` and `increase()` read as a counter's reset.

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
holds a URL's path, a query or a header.

## Logs

The server writes its log to the console and to the file `LOG4J_FILE`, in the image `/var/lib/dc/application.log`,
each line with its time, its thread, its level, its logger and its message. The file grows for as long as the
container lives; it is not rotated.

The level is `INFO`. `LOG4J_LEVEL` or the system property `log4j2.level` changes it for every logger but the rawdata
client's, which logs at `INFO`. The image also holds a configuration that writes every event to the console as one
line of JSON, with the time in milliseconds and a field `timeZone` of `UTC`, and no file:

```sh
docker run \
  -e JAVA_TOOL_OPTIONS=-Dlog4j2.configurationFile=/opt/dc/log4j2-logstash.xml \
  ... data-collector:dev
```

A configuration of your own is mounted in `/conf` and named the same way.

No secret, value of the configuration or credential reaches the log
([What never reaches a log or an answer](security.md#what-never-reaches-a-log-or-an-answer)). The task setting
`debug=true` writes each response a task fetches, its document included, and `LOG4J_LEVEL=DEBUG` the body of each
failed answer. A document may hold what the source holds about people, so use them only with data you may keep in a
log.

## Integrity check and recovery

dc writes each [position](../glossary.md#position) of a topic once. The integrity check reads a topic and tells
whether a position is in it more than once. Recovery copies a topic with such a position to a new topic, up to the
duplicate. Both run over HTTP, and [Integrity check](rest-api.md#integrity-check) and
[Recovery](rest-api.md#recovery) have the endpoints and their fields.

Use the integrity check when a topic must be known to hold each position once: after a crash of the host or of the
content store, or before a system that requires each position once reads the topic. Use recovery when the check found
a duplicate.

### Check a topic

`PUT /check-integrity/<topic>` deletes the topic's index if there is one, and reads the topic from its first message,
keeping each position and message id in an index under `data.collector.lmdb.directory`. It ends at the topic's last
message, when no message comes for `data.collector.integrity-check.timeout` (`PT15S` by default), or when
`DELETE /check-integrity/<topic>` stops it. Its report is written in `report` under the index.

One check of a topic runs at a time, and a check and a recovery do not work on the same topic at once: the second is
answered `409 Conflict`. A check of `acme-keyed-orders`, a topic of 12 orders written by the specification of
[Secrets in a specification](security.md#secrets-in-a-specification), in the stack:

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

The indexes and reports stay until the next check of the same topic removes them. The server keeps the checks and
recoveries since its start in memory; after a restart only their folders are listed.

Not finished: the integrity check and the topic's files ([A topic as files](#a-topic-as-files)) read a topic through
one reader. A check of the topic the server writes as files counts no position, ends `CLOSED` after
`data.collector.integrity-check.timeout`, and stops the files until the server restarts. In the setup `acme`, a check
of `acme-orders` ended with `"checkedPositions" : 0` this way. Check a topic that is not written as files, or turn
`data.collector.dump.enabled` off.

### Recover a topic

`PUT /recovery/<topic>?toTopic=<target>` copies the topic to the target topic, from the index of an integrity check
of the topic, and stops at the duplicate the index names. Run the integrity check first: a topic whose index has no
duplicate position is not recovered.

The copy is written through a second content store with the same configuration and the same encryption keys, so
encrypted content is decrypted and encrypted again for its new place. Keep every key listed for as long as a topic it
encrypted may be recovered. After the copy, recovery reads the target topic from the last copied message and writes
what follows it to `report/tail-report.json` under the target's index.

## Checking a specification file

The image has a command that checks specification files as `POST /specifications/validate` does, and runs nothing: no
server, no port, no topic, no connection and no token. It is `java` with the arguments in `/opt/dc/check.args`, so it
works in the distroless image too. The file `broken.dc` of this run held a specification with no function:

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

It prints one line for each [diagnostic](../glossary.md#diagnostic), with the file and the place in it, or one line
that says the file is valid. Several files are checked in the order given:

| Exit status | When |
|---|---|
| `0` | No file has an error. A file with warnings only prints them. |
| `1` | A file has an error. |
| `2` | A wrong call: no file named, a file that cannot be read, or a plug-in that cannot be loaded. No file is checked. |
| `3` | The check failed on a file: a fault in dc. The files after it are not checked. |

A wrong call or a failed check prints one line on standard error that says why:

```console
$ docker run --rm --entrypoint java data-collector:dev \
    @/opt/dc/check.args /nothere.dc; echo "exit $?"
/nothere.dc: no such file
exit 2
```

The check loads the plug-ins the image ships and those of `/opt/dc/plugins`, so mount the others there as for the
server. It reads the configuration only for the plug-ins' folder, so it does not see whether the server has a setting
a specification reads. From a checkout, `just check <files>` runs it in the stack's image.
[Checking a specification](specifications.md#check-a-specification) tells how to read a diagnostic.

Not finished: the command writes its output in the container's character set, ASCII, so a letter outside ASCII that a
line quotes from the text is written as `?`. Give the encoding before the arguments,
`java -Dstdout.encoding=UTF-8 -Dstderr.encoding=UTF-8 @/opt/dc/check.args ...`, to keep it.
