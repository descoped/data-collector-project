# Administration

How to configure, run and operate the Data Collector server: configuration sources and keys, the Docker image, logging,
metrics, the integrity check and recovery, PostgreSQL, encryption of content, client certificates, and the secret
stores they are read from.

- [Configuration sources](#configuration-sources)
- [Configuration reference](#configuration-reference)
- [The Docker image](#the-docker-image)
- [Running without Docker](#running-without-docker)
- [Logging](#logging)
- [Metrics and profiling](#metrics-and-profiling)
- [Integrity check and recovery](#integrity-check-and-recovery)
- [PostgreSQL](#postgresql)
- [Encryption of rawdata content](#encryption-of-rawdata-content)
- [Client certificates](#client-certificates)
- [Secret stores](#secret-stores)
- [The examples](#the-examples)

## Configuration sources

`io.descoped.dc.server.Server` builds the configuration from these sources, in this order. A key from a later source
replaces the same key from an earlier one.

| # | Source | Read from |
|---|---|---|
| 1 | `application-defaults.properties` | Every match on the class path, in class path order, a later one winning; then the file `application-defaults.properties` in the working directory, if it exists. In the image, the server jar and the core jar each hold one, and the file in the working directory (`/opt/dc`) is the image's, which names the folder of the plug-ins and puts what the server writes under `/var/lib/dc`. |
| 2 | `/conf/application-defaults.properties` | The file, if it exists. |
| 3 | `/conf/application.properties` | The file, if it exists. |
| 4 | `/conf/application-override.properties` | The file, if it exists. |
| 5 | Environment variables with the prefix `DC_` | Every variable whose name starts with `DC_`. The key is the rest of the name, unchanged: `DC_http.port` sets `http.port`. There is no case conversion and no mapping of `_` to `.`. |
| 6 | Java system properties | Every system property, including the JVM's own (`java.version`, `user.dir`, ...). `-Dhttp.port=9991` in `JAVA_TOOL_OPTIONS` sets `http.port`. |

The sources are implemented by `io.descoped.dc.application.server.Configurations`:

- Values are literal. A value that contains `${...}` is not resolved as a reference to another key.
- The profiles of dynamic-configuration (`config.profiles`, `CONFIG_PROFILES`) do not apply to these sources: no
  `application-<profile>.properties` is read.
- A missing file is skipped. A file that cannot be read stops the start-up.

Environment variable names with dots cannot be exported by a POSIX shell, but Docker, Compose and `env` pass them:

```sh
docker run -e 'DC_http.port=9991' -p 9991:9991 data-collector:dev
env 'DC_rawdata.client.provider=memory' java ...
```

```yaml
services:
  data-collector:
    environment:
      - DC_data.collector.worker.threads=8
```

Every key is listed in `GET /health?config`, with its value masked: configuration values never reach health output. A specification reads only the keys that start with
`spec.`, without that prefix: `spec.maskinporten.clientId` is `setting 'maskinporten.clientId'` (see [Specification
language](language/core.md#values)). Values a specification needs, client ids and credentials of the services
it
reads included, are configured under `spec.`; nothing else is visible to it.

## Configuration reference

Every key the server and the engine read, by area. *Defaults file* is the value in the class path
`application-defaults.properties`; *Code default* is what the code uses when the key is absent. A value that cannot be
parsed (for example a non-number where a number is expected) is an error.

### Plug-ins

Read by the server and by the check of specification files at start-up. See [Installing a plug-in](sdk.md#installing-a-plug-in).

| Key | Code default | Meaning |
|---|---|---|
| `data.collector.plugins.dir` | not set: no plug-ins; the image sets `/opt/dc/plugins` | The folder of the plug-ins, each a folder in it with its jar and its libraries. A folder that is not there means no plug-ins. A plug-in that cannot be installed stops the start, naming its folder. A plug-in is code with the server's rights. |

### HTTP server and CORS

Read by `data-collector-server-base` at start-up.

| Key | Defaults file | Code default | Meaning |
|---|---|---|---|
| `http.host` | `0.0.0.0` | `localhost` | Address the HTTP listener binds to. |
| `http.port` | `9990` | none, required | HTTP port. |
| `http.max-body-bytes` | not set | `16777216` (16 MiB) | The largest body the server reads for a specification (`PUT /tasks`, `POST /specifications/validate`, `POST /specifications/dry-run`); a larger one is answered `413` without being read further. A whole number from 1 to 2147483647; the server does not start with any other value. |
| `http.authentication.provider` | not set | `bearer` | The authenticator every request passes: the name of a provider of `io.descoped.dc.application.spi.Authenticator`. The server does not start when no provider has the name. |
| `http.authentication.bearer.secret` | not set | none, required by `bearer` | The name of the secret that holds the token of the `bearer` provider: a request is authenticated by `Authorization: Bearer <token>`. See [The server's token](#the-servers-token). |
| `http.authentication.secrets.*` | not set | none, required by `bearer` | The secrets provider the token is read with, and its settings without the prefix: `http.authentication.secrets.provider=mounted` is the provider's `secrets.provider` (see [Secret stores](#secret-stores)). |
| `http.authentication.safe.*` | not set | safe-buffers' defaults | The guarded memory the token is read into, as `safe.*` (`memory.guard`, `memory.lock`). |
| `http.cors.allow.origin` | not set | not set: CORS is off | Comma-separated regular expressions. An `Origin` that one of them matches in full is allowed. Setting it turns CORS on. |
| `http.cors.allow.methods` | not set | `POST,GET,PUT,DELETE,HEAD` | Methods a preflight may ask for. |
| `http.cors.allow.header` | not set | `Content-Type,Authorization` | Headers a preflight may ask for; also sent as `Access-Control-Expose-Headers`. |
| `http.cors.allow.credentials` | not set | `false` | `true` adds `Access-Control-Allow-Credentials: true`. |
| `http.cors.allow.max-age` | not set | `900` | `Access-Control-Max-Age` of a preflight, in seconds. |
| `prometheus.defaultExports.disabled` | not set | `false` | `true` leaves out the JVM and process metrics of the Prometheus client (`JvmMetrics`). |

How authentication and the CORS handler apply these is described in [REST API: authentication and
CORS](rest-api.md#authentication-and-cors).

#### The server's token

The token every endpoint requires is a secret, so it is never a value of dc's configuration, where every worker and
plug-in, `/health?config` and the environment of the process would hold it. `http.authentication.bearer.secret` names
it, and the server reads it at start with the secrets client of `http.authentication.secrets.*`, keeps only its SHA-256
digest, made in guarded memory, and closes it. One final line break after the token is left out. The server does not
start without a secret named, with a provider no provider has the name of, with a secret that is not found, or with a
token shorter than 32 bytes; the messages name the keys and the secret, never the token. With a directory of secret
files (a Kubernetes or Docker secret, a bind mount):

```sh
mkdir -p dc-secrets && openssl rand -hex 32 > dc-secrets/bearer-token   # once; the container's user must read it
```

```properties
http.authentication.secrets.provider=mounted
http.authentication.secrets.mounted.directory=/dc-secrets
http.authentication.bearer.secret=bearer-token
```

The clients send the file's content: `curl -H "Authorization: Bearer $(cat dc-secrets/bearer-token)" ...`.

### Content store

| Key | Defaults file | Code default | Meaning |
|---|---|---|---|
| `content.stream.connector` | `rawdata` | none in the server | The content store provider. The image contains the `rawdata` connector only. (A `Worker` used as a library defaults to `discarding`; see [Developer guide](developer-guide.md).) |
| `rawdata.client.provider` | `memory` | none | The rawdata-client provider. The image contains `memory` and `discard` (part of rawdata-client-api), `filesystem`, `gcs`, `s3` and `postgres`. |

The rawdata connector passes the whole configuration to rawdata-client, which reads its provider's keys. Those keys
belong to rawdata-client; see the [rawdata-client project](https://github.com/descoped/rawdata-client-project). The
example profiles use these:

| Profile | Keys (rawdata-client) |
|---|---|
| `filesystem`, `filesystem-secrets` | `filesystem.storage-folder=/target/avro/rawdata-store`, `local-temp-folder=/target/avro/temp`, `avro-file.max.seconds=60`, `avro-file.max.bytes=67108864`, `avro-file.sync.interval=200`, `listing.min-interval-seconds=0` |
| `gcs` | `gcs.bucket-name`, `gcs.service-account.key-file=/certs/gcs-secret/gcs_sa_test.json`, `gcs.listing.min-interval-seconds=30`, `local-temp-folder=/target/_tmp_avro_`, `avro-file.max.seconds=86400`, `avro-file.max.bytes=67108864`, `avro-file.sync.interval=524288` |
| `s3` | `s3.bucket-name`, `s3.region=eu-north-1`, `s3.prefix=rawdata/`, `s3.listing.min-interval-seconds=30`, `local-temp-folder=/target/_tmp_avro_`, `avro-file.max.seconds=86400`, `avro-file.max.bytes=67108864`, `avro-file.sync.interval=524288` |
| `postgres` | `postgres.driver.host=dc-postgres-db`, `postgres.driver.port=5432`, `postgres.driver.user=rdc`, `postgres.driver.password=rdc`, `postgres.driver.database=rdc`, `rawdata.postgres.consumer.prefetch-size=100`, `rawdata.postgres.consumer.prefetch-poll-interval-when-empty=1000` |

The class path defaults also hold the `postgres.driver.*` and `rawdata.postgres.consumer.*` keys above, with
`postgres.driver.host=localhost`, and `file.system.provider.directory=/rawdata`, which no code in the image reads.

`local-temp-folder` is also read by the server: the recovery content store uses its value with the suffix `-recovery`.

**`local-temp-folder` must be on durable, persistent storage** with the `filesystem`, `gcs` and `s3` providers. dc's
durability rests on it:

- rawdata-client writes each publish to its buffer file in `local-temp-folder` before it returns, and forces the
  file to disk every `avro-file.sync.interval` bytes.
- When the next process opens the topic, rawdata-client uploads what a crashed process left there.
- dc counts a returned publish as committed and resumes after it.

That holds only if the folder survives the process, the container and the machine (a stop, a restart or a replaced
instance); what a crash of the machine itself can lose is below.

**What a crash loses.** A returned publish survives a crash of the process or the container while the machine keeps
running: what was written to the file is in the operating system's cache and reaches the disk. An operating system
crash, a power loss, or a host that fails under its volume can lose what was not yet forced to disk: up to
`avro-file.sync.interval` bytes per topic, which with the `gcs` and `s3` profiles (512 KiB) can be many publishes. dc then
resumes behind those positions without knowing that they are missing. A smaller `avro-file.sync.interval` narrows that
loss and costs more disk syncs (the `filesystem` profile uses 200 bytes, which syncs nearly every publish; the `gcs`
and `s3` profiles 524288).

| Storage for `local-temp-folder` | Durable? |
|---|---|
| A persistent block device: AWS EBS, GCE persistent disk, Azure managed disk | yes |
| A Kubernetes `PersistentVolume` backed by such a device | yes |
| A local disk of a server that is not rebuilt | yes |
| EC2 instance store (ephemeral) and other instance-local NVMe that is wiped when the instance stops or is replaced | **no** |
| The container's writable layer, a Kubernetes `emptyDir`, or `tmpfs` | **no** |

On storage that is not durable, the guarantees fall away. A crash, a restart on another machine, or a replaced
instance loses every publish that was not yet uploaded (up to one upload window, `avro-file.max.seconds`). dc then
resumes behind them without knowing that anything is missing, so the topic silently lacks those positions. The
examples mount `/target` from the host.

The `postgres` provider does not use `local-temp-folder`: it commits each publish in the database, so a returned
publish survives a host crash as far as the database's storage is durable and its `fsync` and `synchronous_commit`
settings are on (PostgreSQL's defaults).

**Limits.** rawdata-client refuses, the same in every provider, a position longer than
`rawdata.limits.max-position-bytes` (2000 bytes in UTF-8 by default) and a publish call that carries more than
`rawdata.limits.max-publish-bytes` (256 MiB by default, at most 512 MiB): the sum of its messages' positions, content
keys and content. dc publishes in as many calls as the publish limit needs, so only an entry that is larger than the
limit on its own, with all its documents and its manifest, is refused. A refused publish fails the task, and nothing
after it is published; a task started again writes the refused position again, so raise the limit (or change the
specification) first. The recovery content store reads the same keys.

**One dc server writes a topic.** rawdata-client checks it in every provider: when a second process publishes to a
topic, the first one's next publish (or, with the Avro providers, a later publish, flush or close) fails with
`RawdataWriterConflictException`, so two writers never merge into one stream. The task that fails stops, as after any
refused publish. Run each specification's topic on one server, and do not recover into a topic that a task writes.
Several servers may read a topic.

**Object stores.** `gcs` and `s3` upload over HTTP/1.1 by default. `gcs.http.version` and `s3.http.version`
(`http-1-1`, `http-2`; `s3` also `http-3`) and `gcs.http.connections` and `s3.http.connections` change that. In
rawdata-client's measurements HTTP/2 was faster only from within the bucket's region (with GCS, HTTP/2 on one
connection), and slower across regions; measure before you change it. With the Avro providers, uploads that fail three
times in a row hold back further uploads for 30 seconds (`avro-file.upload.circuit-breaker.*`): the windows stay in
`local-temp-folder` and are uploaded when the store answers again, and a publish over
`avro-file.max.pending-uploads` waiting windows is refused meanwhile.

**S3 credentials** come from the AWS default chain, as the AWS CLI finds them: the `AWS_ACCESS_KEY_ID`,
`AWS_SECRET_ACCESS_KEY` and `AWS_SESSION_TOKEN` variables, web identity (EKS), a profile (`AWS_PROFILE`), the ECS or
EKS container endpoint, or the EC2 instance's role. `s3.credentials=static` with `s3.access-key-id` and
`s3.secret-access-key` exists, but prefer a role: a key in a configuration file is a secret on disk. `s3.endpoint`
points the provider at an S3-compatible store, which must honour `If-None-Match: *` on `PutObject` for the one-writer
check to work. `s3.sse` and `s3.sse-kms-key-id` ask for server-side encryption on every upload. See the
[s3 provider](https://github.com/descoped/rawdata-client-project/blob/master/docs/modules/rawdata-client-provider-s3.md).

### Encryption

Read by the rawdata connector. See [Encryption of rawdata content](#encryption-of-rawdata-content).

| Key | Default | Meaning |
|---|---|---|
| `rawdata.encryption.secrets.provider` | not set | The secrets-client provider that holds the keys: `mounted`, `google-secret-manager`, `aws-secrets-manager` or `safe-configuration`. Required once any `rawdata.encryption.*` key is set. |
| `rawdata.encryption.secrets.*` | not set | The provider's own keys, each given to it with `rawdata.encryption.` taken off: `rawdata.encryption.secrets.mounted.directory` is the provider's `secrets.mounted.directory`. See [Secret stores](#secret-stores). |
| `rawdata.encryption.keys` | not set | The names of the secrets that hold the keys, newest first, separated by commas: the first encrypts, each decrypts what names it. Each key is 32 bytes, or 44 characters of Base64. |
| `rawdata.encryption.safe.*` | not set | The guarded memory of the secrets client and the keys: `rawdata.encryption.safe.memory.lock`, `.memory.guard`. |

### Engine and HTTP client

Read by the engine (`data-collector-core`) when a task is built. Every task gets the whole configuration.

| Key | Code default | Meaning |
|---|---|---|
| `data.collector.worker.threads` | available processors + 2 | The most entries each task works on at once. Its pages and entries run on virtual threads; a page takes no place. |
| `data.collector.http.version` | `HTTP_2` | `HTTP_1_1` or `HTTP_2` (any case). |
| `data.collector.http.redirects.max` | `10` | The most redirects a request follows, a whole number from 0; `0` follows none, and a redirect is the request's answer. The client never follows one: dc follows each hop itself ([Redirects and the address guard](#redirects-and-the-address-guard)). |
| `data.collector.http.allowed-addresses` | not set | The addresses that a request to a host the text does not write, or a redirect, may reach although the address guard refuses them: CIDRs (`10.20.0.0/16`, `fd00::/8`), single addresses and host names, separated by commas or spaces. A wrong entry refuses each task, naming the key and the entry's number. See [Redirects and the address guard](#redirects-and-the-address-guard). |
| `data.collector.http.max-body-bytes` | `268435456` (256 MiB) | The most bytes of a body dc holds or stores whole, counted as it decodes them; a larger one fails the request (`response.too-large`) and stores nothing. A whole number from 1, under 2 GiB. Such a body is held in memory, and a task works on several at once, so keep it far under the heap: at the end of a body it is briefly in memory twice. See [The body of an answer](language/api.md#the-body-of-an-answer). |
| `data.collector.http.max-stream-bytes` | `8589934592` (8 GiB) | The most bytes of the file `json-items` or `xml-items` reads, counted decoded, a gzip file unzipped. The file is in the temporary directory (`java.io.tmpdir`), owner-only, and a gzip download needs room there for both the compressed and the unzipped file. A whole number from 1. |
| `data.collector.http.hostMapping` | not set | Sends every request for an origin (`scheme://host[:port]`) to another base URL instead: `origin=baseURL` pairs separated by `;`. The manifest keeps the URL the specification asked for. A mapped request keeps all its headers, credentials included, so each task logs a warning with the number of mapped origins (not the values). Meant for tests and staging against a recorded or simulated source; dc follows a redirect against the URL it asked for, so a redirect to a mapped origin is mapped too, and the address guard does not check a mapped origin (where it goes is the operator's choice). An origin may appear once. |
| `data.collector.http.client.timeout.seconds` | `20` | Connect timeout of the HTTP client. |
| `data.collector.http.request.timeout.seconds` | `15` | How long to wait for each response. |
| `data.collector.http.request.retryCount` | `3` | Attempts per request, counting the first. |
| `data.collector.http.request.napOnRetryInMillis` | `150` | Pause between attempts, in milliseconds. |
| `data.collector.http.retry-after.max` | `PT5M` | The longest wait a source's `Retry-After` may ask for, on a `429` or a `503` the request does not take; an ISO-8601 duration. A request that is asked to wait longer fails at once, with a message that names this key, and the host is paused this long, since it asked for a wait. See [A busy source](language/api.md#requests). |
| `data.collector.http.backoff.first` | `PT1S` | The most a request waits before its next attempt after a `429` or a `503` without a `Retry-After`; doubled after each attempt after it, each wait between none and all of it, at random (full jitter). An ISO-8601 duration. |
| `data.collector.http.backoff.max` | `PT1M` | The longest wait of that back-off; not shorter than `data.collector.http.backoff.first`. An ISO-8601 duration. |
| `data.collector.http.user-agent` | `data-collector/<version>` | The `User-Agent` of every request whose source, login and own headers set none. It replaces dc's whole value, the contact too. |
| `data.collector.http.contact` | not set | How the owner of a site reaches whoever runs this dc: an `http` or `https` URL with no user, or a `mailto:` address, without spaces, parentheses or a backslash. dc's `User-Agent` names it: `data-collector/<version> (+<contact>)`. Set one for any crawl: a site's owner who can reach you asks before blocking you. The image sets none, as it is the operator's to give. It is sent to every host dc reaches, and shown in a dry run and in each stored manifest. A value of another form fails the server's start, naming the key, never the value. |
| `data.collector.http.accept-language` | not set (no header) | The `Accept-Language` of every request whose text sets none: language ranges, each with an optional weight, such as `nb-NO, nb;q=0.9, en;q=0.8` (RFC 9110 12.5.4). A value of another form fails the server's start, naming the key, never the value. |
| `data.collector.limits.block-cool-down` | `PT15M` | How long a block of a host lasts (a challenge page, or refusals from a host that answered before) before one request probes it again. An ISO-8601 duration. |
| `data.collector.limits.wait-for-block` | `false` | `true` makes a request to a blocked host wait until the block's cool-down ends; by default it fails at once, and its run ends `FAILED`, naming the host and why. |
| `data.collector.limits.blocks-per-run` | `2` | The blocks of a host a task meets that end its work on the host: each of its later requests there fails at once, saying the block holds for the rest of the run. Other tasks, and tasks started later, probe the host after the cool-down. A whole number, 1 or more. |
| `data.collector.limits.idle` | `PT10M` | How long the host limiter keeps a host that no task uses in memory; then it is dropped, what it learned written to the store of host state, and the next task starts the host from what the store keeps. An ISO-8601 duration. |
| `data.collector.limits.forget` | `P7D` | How long after a host's last block the ceiling the block left (half the requests at once at the block) holds; then it rises again, so a host that was busy once is not slow for ever. A host the store of host state has not written for twice this long, with no block in force, is forgotten. An ISO-8601 duration above zero: zero or a negative duration is refused, and the server does not start, naming the key. The server reads it once when it starts, for what the store keeps; each task reads it the same way when it is built, for its own hosts in memory. |
| `data.collector.parallel.queueBuffer.threshold` | not set (off) | A value above `0` makes `items` wait for the entries it started to finish after every this many entries of a page, for a page split by a query. `json-items` and `xml-items` wait after every thousand entries, whatever the value. |
| `data.collector.print-specification` | `false` | `true` logs each task's specification (the canonical text of its model, with the values of secret headers, parameters, arguments and query parameters masked; a secret written into another text, such as a body, is logged as written) when the task starts. |
| `data.collector.secret-headers` | not set | Further secret headers, comma-separated, for services whose security schemes use headers of their own. See [Secrets in logs, messages and health](#secrets-in-logs-messages-and-health). |

### Redirects and the address guard

The HTTP client follows no redirect. dc follows each one itself, one hop at a time, at most
`data.collector.http.redirects.max` (10) for a request: each hop takes a place at the host limiter's gate of its own
host, carries only the credentials that may go to its origin (what is left out is logged at `INFO` by name and origin,
never a value), and is refused from `https` to `http`, in a loop and past the most. [Redirects](language/api.md#redirects)
says what is followed and how.

**The address guard.** Before each hop of every request is sent, the first included, dc resolves its host and checks
the addresses. A host the text does not write, one a value, a setting or a call fills in (a link from the source's
answer) or one a redirect leads to, is refused (`address.refused`, the run's failure names the origin and the kind of
address, never the address) when an address is:

| Kind | Addresses |
|---|---|
| loopback | `127.0.0.0/8`, `::1` |
| link-local | `169.254.0.0/16`, `fe80::/10` |
| private | `10.0.0.0/8`, `172.16.0.0/12`, `192.168.0.0/16`, `fc00::/7` |
| shared | `100.64.0.0/10` |
| unspecified | `0.0.0.0/8`, `::` |
| multicast or broadcast | `224.0.0.0/4`, `ff00::/8`, `255.255.255.255` |
| a cloud's metadata service | `169.254.169.254`, `fd00:ec2::254`, `100.100.100.200`, and `metadata.google.internal` by its name |

An IPv4 address inside an IPv6 one (`::ffff:10.0.0.1`, `::10.0.0.1`, or behind the NAT64 prefix `64:ff9b::/96`) is
read as the IPv4 address, and an IPv6 literal in its canonical form, whatever its spelling. A host that is a number
but not an IPv4 address in its one canonical form (four decimal parts from 0 to 255 without a leading zero) is refused
on every request, a host the text writes too, since a parser of the old forms of IPv4 reads it as an address:
`2852039166`, `169.254.43518`, `0xa9.0xfe.0xa9.0xfe` and `0251.0376.0251.0376` are each `169.254.169.254` to a
browser or the C library, which a plug-in's fetcher may use. Such a name that cannot be resolved is refused too (`address.unresolved`, an attempt that failed), since
its address cannot be checked. A host the text writes is the author's choice and passes: the source's, a
`limits for` block's, an origin a login lists, an `oauth` login's issuer, and the host of a request's URL whose
scheme and host come before its first `${` (`https://api.example.no/v1/${id}` writes `api.example.no`; `${link}` and
`https://${host}/v1` write none), so a deployment's own private service that the text writes needs no entry. A
metadata service is refused there too, on every request, by its name, its address literal and what its name resolves
to (for a request a plug-in's fetcher fetches, by its name and literal only, since dc does not connect for it). An
origin the host mapping sends elsewhere is not checked. Later, the crawl checks every link it finds the same way.

**An `oauth` login's token endpoint** is the issuer's metadata, not the text: on a host other than the issuer's, the
token endpoint and its mTLS alias get the whole guard, and one on a private address (an issuer inside the deployment's
network) needs its address in `data.collector.http.allowed-addresses`. The issuer's own host is written in the text
and passes ([auth 1](language/auth.md#discovery)).

**The allow list.** `data.collector.http.allowed-addresses` lets a deployment reach its own private services through a
host the text does not write, or a redirect: an address in a listed block, or a host listed by its name, passes, a
metadata service too. Empty by default.

**What the guard does not remove: a name whose address changes.** The guard resolves a name with
`InetAddress.getAllByName` just before the hop is sent, and the JDK's HTTP client resolves it again, the same way, when
it opens a connection; `java.net.http` cannot be given the address that was checked (it has no resolver of its own per
client, only the JVM's, and a request to the address itself would lose the TLS name check and SNI). Both read the
JVM's cache of names, whose answers live `networkaddress.cache.ttl` seconds (30 by default when no security manager
is installed; a security property in `java.security` or `-Dsun.net.inetaddr.ttl`): the client mostly reads the answer
the guard checked. The window is a cache entry that ends between the check and the connection, and a connection
opened while the guard did not run (the client keeps HTTP/2 and HTTP/1.1 connections to a host it has reached): a name
whose DNS answer changes then, with a short time to live of its own (DNS rebinding), can lead a request to an address
the guard would refuse. A longer `networkaddress.cache.ttl` narrows the window and does not close it. Where that
matters, run dc where its network cannot reach what it must not (an egress firewall or a network policy that blocks
the private and metadata ranges), which also covers a plug-in's fetcher.

### The store of host state

What the host limiter learned of a host and a block of the host outlive a restart of the server: the server keeps
them in LMDB, in the directory `_host-limits` under `data.collector.integrityCheck.database.location` (a name no topic
can have, so an integrity check never removes it, and neither `GET /recovery` nor `GET /check-integrity` lists it), one
database `host-limits`, keyed by the host name. Each host's value is a small JSON object with a `version` (1): the limit
at once, where slow start ended, the ceiling a block left, the latency baseline, a block in force (until when, why, its
count), the host's blocks so far (so the next block after a restart counts on from them), when the host last blocked
dc and when it was written. No URL, no header and no body. A value of a version this dc does not read is ignored and
logged at WARN by the host's name, once per host while the server runs, never a failure.

It is written at once on a block (before the request that met it fails) and when an operator clears one
(`DELETE /limits/<host>`); otherwise at most once a minute per host when what was learned changed, and when the host
is dropped from memory (`data.collector.limits.idle`) or the server stops. It is read when a task first reaches a host
after a start: a block still in force holds (a request fails at once, saying when the block ends, unless
`data.collector.limits.wait-for-block`), and the host starts where it was. A crash loses at most the last minute of
learning, never a block. The store is opened when the server starts: one that cannot be opened (the directory cannot
be made or is not writable) fails the start. A write that fails later is logged at WARN by the host's name and counted
in the health section `host-state-store`; the limiter goes on in memory and no task fails for it.

| Key | Code default | Meaning |
|---|---|---|
| `data.collector.limits.hosts-kept` | `10000` | The most hosts the store keeps; a new host past it drops the one written longest ago. A whole number, 1 or more. |

To keep it across containers, mount a volume on the directory of `data.collector.integrityCheck.database.location`.
Two servers in one JVM on the same directory (tests) share one store, with the settings of the server that opened it
first.
A worker built alone (tests, samples) keeps the same state in memory, for as long as it lives.

### Several instances of dc on one host

A host's limits are usually counted per address: when several instances of dc send to the same hosts from one address
(replicas, several servers behind one NAT), they must press each host no harder together than one would. They do when
they share one store of host state, `postgres`: then each host has one budget per egress, and each instance holds a
lease on a share of it, renewed every `data.collector.limits.lease`.

- **The budget** of a host is the strictest of the ceiling a block left (the lowest any instance met, until
  `data.collector.limits.forget`) and the `at most n at once` of the tasks of every instance on the host; its spacing
  is the longest `at most n per second` of any of them. While neither is bounded nothing is divided: each instance's
  limiter learns the host from its own answers, and a cut on one does not wait for the others.
- **Shares**: the budget is divided among the instances holding a lease, by what each used in its last lease: an idle
  instance gives its part to the busy ones, and takes a part back within about a second when a request of its own
  waits. The shares of the live leases never add up to more than the budget; a part one instance gives up is the
  others' once its requests in flight are answered, at their next renewal. A share is a cap at the instance's gate, as
  the caps of its tasks are.
- **An instance that stops** gives its leases back; **one that crashes** loses them when they expire, three lease
  periods after their last renewal, and its parts return to the others.
- **A block** one instance meets is written to the store at once; the others take it at their next renewal (within one
  lease period) and pause the host as if they had met it. `DELETE /limits/<host>` on any instance clears it in the
  store, and the others clear it at their next renewal. What one instance learns of a host is written with its lease.
- **When the store cannot be reached**, each host of the instance falls back to the safe share, one request at once
  (and the spacing of its tasks' caps times the instances it last saw), until its lease is renewed again: an outage
  never makes dc press harder. The first failure of an outage is logged at WARN, its end at INFO, with no host in the
  message; the health section `host-state-store` shows `reachable` and how many hosts are in their safe share
  (`fallback`), and `GET /limits` shows each host's `share`, `instances` and `fallback`.
- **Clocks**: a lease's end is written by the instance that renews it, on its own clock, and read by the others on
  theirs, so instances that share a store need their clocks kept in step (NTP), with a difference well under
  `data.collector.limits.lease`; else a lease ends early for some (a share granted twice) or late (a crashed
  instance's share returns late).
- **Refresh tokens** of `oauth` logins (`grant refresh token`) are renewed one at a time across the instances: each
  renewal takes a lock in the store, a record of its own under the key `refresh-token ` and the SHA-256 of the secret's
  name, which is no host and holds no part of the token, renews its lease every 40 seconds while it runs, and gives it
  back once the rotated token is written; a lease not renewed ends after two minutes, and a renewal that lost its lock
  sends nothing more ([The refresh token grant](language/auth.md#the-refresh-token-grant)).
- **The budget key** is the host name and the egress, `host@egress` (never a URL). Leave
  `data.collector.limits.egress` unset when every instance sends from one address; give instances that send from
  different addresses each the name of theirs, so each address has a budget of its own.

| Key | Code default | Meaning |
|---|---|---|
| `data.collector.limits.store` | `local` | The store of host state: `local`, the server's LMDB, which one instance uses; or the name of a provider of `io.descoped.dc.api.limits.HostStateStoreInitializer` on the module path or in a [plug-in](sdk.md#installing-a-plug-in), such as `postgres`, which instances share. A name no provider has fails the start, naming the stores the server has; a setting the provider requires that is missing fails it, naming the key. |
| `data.collector.limits.egress` | not set: one egress | The name of the address or network this instance sends from: letters, digits and `. _ : / -`, up to 100, in any case. |
| `data.collector.limits.lease` | `PT10S` | How often an instance renews its lease on each host's budget; a lease expires three of these after its renewal; also how long the store `postgres` refuses calls after it could not reach its database. An ISO-8601 duration from `PT0.001S` to `PT1H`. |

#### The store `postgres`

The module `data-collector-limits-postgres` keeps the budgets in PostgreSQL (18): a table `dc_host_budgets` (the
budget key, the host's state in the JSON form of the store of host state, when it was written and when its block ends)
and a table `dc_host_leases` (a row per instance of a budget: its share, what it used and wants, the caps of its tasks,
when it expires), deleted with its budget. Each read and write is one short transaction; a renewal locks the budget's
row (`SELECT ... FOR UPDATE`), so the renewals of one host from every instance run one after the other, and one ended
by PostgreSQL for a deadlock or a serialization failure is tried again, at most three times. At its first start on a
database the store makes its tables, under an advisory lock, and notes their version (1) in `dc_host_limits_version`;
tables of another version refuse the start. The user needs `CREATE` on the schema the first time, and `SELECT`,
`INSERT`, `UPDATE` and `DELETE` on the tables after.

| Key | Code default | Meaning |
|---|---|---|
| `data.collector.limits.postgres.host` | required | The server's host name or address. |
| `data.collector.limits.postgres.port` | `5432` | Its port. |
| `data.collector.limits.postgres.database` | required | The database. |
| `data.collector.limits.postgres.user` | required | The user. |
| `data.collector.limits.postgres.schema` | the user's search path | The schema of the tables, a name in lower case. |
| `data.collector.limits.postgres.ssl-mode` | `verify-full` | `verify-full` (TLS, the chain and the host name verified), `verify-ca` (the chain only) or `disable` (no TLS, for a database on a private network). |
| `data.collector.limits.postgres.ssl-root-cert` | the JVM's trust store | A file of the certificates that sign the server's. |
| `data.collector.limits.postgres.timeout` | `PT5S` | How long a connection may take to open, and twice that a statement. |
| `data.collector.limits.postgres.password` | not set: no password | The name of the secret that holds the password, read with the secrets client. |
| `data.collector.limits.postgres.secrets.*` | not set | The secrets client: `.secrets.provider` (`mounted`, `safe-configuration`, `google-secret-manager`, `aws-secrets-manager`) and the provider's own keys, as for the encryption keys. Required with `.password`. |

The password is never in dc's configuration, a log or a message: the configuration names the secret, which the
secrets client keeps in guarded memory; it is a string only while a connection opens, as the JDBC driver takes it. A
failure names the SQL state alone (`28P01`: the password is wrong; `08001`: the server cannot be reached), never a
setting. The store keeps one connection, opened again after a failure. It fails fast: once the database cannot be
reached (a connection cannot be opened, or is lost), every call is refused at once, without trying, for one
`data.collector.limits.lease`, and then the next call tries again; so in an outage each host falls to the safe share
at once, and no request waits for a connection's timeout behind another. `data.collector.limits.hosts-kept` bounds it
as it does the LMDB store.

**The image does not ship it**: the image ships the content store connector `rawdata`, the query language `css` and
the fetcher `browser` only. The provider is one small jar, which is added as a [plug-in](sdk.md#installing-a-plug-in):
a folder of its own in the folder of the plug-ins. The JDBC driver, which it finds as a provider of `java.sql.Driver`, and the secrets client
are in the image already; elsewhere than on dc's image, put the driver's jar beside it unless dc has one.

```sh
mkdir -p plugins/limits-postgres
cp data-collector-limits-postgres-MAJOR.MINOR.PATCH.jar plugins/limits-postgres/
docker run --volume "$PWD/plugins:/opt/dc/plugins:ro" --volume "$PWD/conf:/conf:ro" --volume "$PWD/secrets:/secrets:ro" \
  -p 9990:9990 descoped/data-collector:MAJOR.MINOR.PATCH
```

or build an image of your own on dc's that holds it:

```dockerfile
FROM descoped/data-collector:MAJOR.MINOR.PATCH
COPY data-collector-limits-postgres-MAJOR.MINOR.PATCH.jar /opt/dc/plugins/limits-postgres/
```

No jar of dc is released: build the module of the version of the image
(`./mvnw package -pl data-collector-limits-postgres -am`, in `data-collector-limits-postgres/target`). Then set, for
each instance:

```properties
data.collector.limits.store=postgres
data.collector.limits.postgres.host=db.internal
data.collector.limits.postgres.database=dc
data.collector.limits.postgres.user=dc
data.collector.limits.postgres.password=dc-limits-password
data.collector.limits.postgres.secrets.provider=mounted
data.collector.limits.postgres.secrets.mounted.directory=/secrets
```

The tests of the provider run against a PostgreSQL 18 that the environment names (CI starts one as a service of the
build job); without `DC_LIMITS_POSTGRES_HOST` they are skipped. To run them on a machine with Docker:

```sh
docker run -d --rm --name dc-limits-postgres -p 127.0.0.1:55432:5432 \
  -e POSTGRES_USER=dc -e POSTGRES_DB=dc -e POSTGRES_PASSWORD=a-password-of-your-own \
  postgres:18@sha256:64c8b0d31e4ab6ea665e8426ea406a94bf52de3c05b3a4a8bf713704eefa9328
DC_LIMITS_POSTGRES_HOST=127.0.0.1 DC_LIMITS_POSTGRES_PORT=55432 DC_LIMITS_POSTGRES_USER=dc \
  DC_LIMITS_POSTGRES_DATABASE=dc DC_LIMITS_POSTGRES_PASSWORD=a-password-of-your-own \
  ./mvnw verify -pl data-collector-limits-postgres -am
docker stop dc-limits-postgres
```

### Tasks

Read by the server (`data-collector-server`) at start-up; a value that is not a whole, non-negative number of seconds
stops the start.

| Key | Code default | Meaning |
|---|---|---|
| `data.collector.worker.stop.timeoutInSeconds` | 30 | When the server stops, how long it waits for the running tasks it cancels before it closes the content store. It waits as long for the integrity checks, and as long for the recoveries, it stops: up to three times the value in all. Give the container at least that long to stop (`docker stop --time`, `stop_grace_period`, `terminationGracePeriodSeconds`); Docker's default is 10 seconds. |

### Task settings

The defaults of a task's settings, which `PUT /tasks?limit=…&read-ahead=…&debug=…` gives each task
([REST API](rest-api.md#put-tasks)). A task that gives a setting uses its own; one that does not uses these. A
`Worker` built in Java reads them from its configuration, and its builder's `stopAtNumberOfIterations`, `readAhead`
and `debug` win over them. The server checks the three when it starts: a value its key does not take (a limit below
1, a read-ahead below 0, a debug other than `true` or `false`) stops the start with a message that names the key, never
the value. A blank value is not set.

| Key | Code default | Meaning |
|---|---|---|
| `data.collector.task.limit` | not set | The entry limit: the stream ends early, once the count of entries started and of `items` steps after the first reaches it. A whole number from 1. Not set: no limit. |
| `data.collector.task.read-ahead` | 0 | How many positions a feed reads ahead of what is published: the next page is asked for while fewer than this are counted and not yet published. A whole number from 0; 0 asks for the next page once a page is complete. |
| `data.collector.task.debug` | `false` | `true` or `false`. `true` logs, at `INFO` of `io.descoped.dc.core.engine.Functions`, each response a task fetches: its status and URL (masked), the names its step sees (secret values masked) and the document. |

### Crawls

Read by each run of a crawl ([crawl 1](language/crawl.md#a-run)); a value its key does not take fails the run before
it sends anything, naming the key, never the value.

| Key | Code default | Meaning |
|---|---|---|
| `data.collector.crawl.max-pages` | 10 000 | The most entries of a crawl whose text has no `pages at most`, and the most a text may say: one above it fails the run at its start. For a crawl without `pages at most` it is part of the crawl's fingerprint, so a change of it refuses a resume of that crawl on its topic (give the run a new topic). |
| `data.collector.crawl.robots-override-hosts` | not set | The hosts on which a crawl's `robots allow` may override `robots.txt`, exact (`www.example.no`) or every subdomain (`*.example.no`), joined with `,`. A `robots allow` on a host not listed fails the run before it sends anything: a text alone never overrides `robots.txt`. |
| `data.collector.crawl.max-crawl-delay` | `PT30S` | The longest `crawl-delay` of a `robots.txt` a crawl keeps to; a longer one fails the run at its start, naming the host. |
| `data.collector.crawl.failures-in-a-row` | 10 | The entries in a row, in the crawl's order, that failed (a 5xx, a 429 or no answer after the attempts) at which the run fails. |
| `data.collector.limits.crawl-default.at-once` | 2 | At most at once at a host of a crawl's scope whose text declares no `limits`. |
| `data.collector.limits.crawl-default.spacing` | `PT0.5S` | The least time between two starts at such a host, an ISO-8601 duration. |

A crawl resumes from its page topic, which it reads back: it runs on a content store that keeps content (`rawdata`).

### The fetcher `browser`

Read when a run first fetches through `browser` ([The browser fetcher](architecture.md#the-browser-fetcher)); a value
its key does not take fails every request of the run through it, and the log names the key, never the value.

| Key | Code default | Meaning |
|---|---|---|
| `data.collector.browser.endpoints` | not set | The CDP endpoints of the Lightpanda browsers that render pages, each a `ws://` or `wss://` URL (`ws://lightpanda:9222/`), joined with `,`. This list or the next is set. |
| `data.collector.browser.slots-per-endpoint` | 5 | The pages each endpoint renders at once; start Lightpanda with `--cdp-max-connections` of the same number. |
| `data.collector.browser.page-requests` | 100 | The most requests a page may make besides its document; the rest are failed. 0 lets a page make none. |
| `data.collector.browser.chromium.endpoints` | not set | The DevTools servers of the Chromium browsers that open the sessions of journeys (`engine = 'chromium'`), each an `http://` URL with a host and a port and nothing else (`http://chromium:9222`), joined with `,`; one session at a time each. |
| `data.collector.browser.chromium.egress-proxy` | not set | The egress proxy every request of a session goes out through, an `http://` URL with a host and a port as the browser reaches it (`http://egress:3128`). Without it no session opens. |
| `data.collector.journey.allowed-origins` | not set | The origins a journey's browser may open and wait for, the sites and their identity providers (`https://www.example-bank.no,https://idp.example.no`), joined with `,`; dc checks each URL of a journey against it when its run starts, and the issuer's authorization endpoint of a login of the authorization code grant once its request is pushed. Without it no journey runs (`journey.origin-not-allowed`). |

Lightpanda runs in containers of its own, from its official image pinned by its digest, never in dc's image:

```sh
docker run -d --name lightpanda -e LIGHTPANDA_DISABLE_TELEMETRY=true \
  lightpanda/browser:1.0.7@sha256:7572ed0f6b9e40082bccdc9b7a5d70958f2fb4ab84741419271e1d45919fbc28 \
  /bin/lightpanda serve --host 0.0.0.0 --port 9222 --cdp-max-connections 5 --block-private-networks \
  --advertise-host lightpanda
```

- `--advertise-host` is the name dc reaches it by, the host of its URL in `data.collector.browser.endpoints`
  (`lightpanda` for `ws://lightpanda:9222/`). Lightpanda answers a connection whose `Host` header is another name with
  `403`, so every fetch through it fails; an IP address and `localhost` it takes without the option. So each browser
  needs a name of its own, and replicas behind one name do not do.
- `--block-private-networks` is required: dc's guard checks the address of each request of a page, and Lightpanda
  checks again the address it connects to, so a name that resolves to a private address after dc's check is refused
  too. A site on a private network that dc may reach (`data.collector.http.allowed-addresses`) is let through by
  `--block-cidrs -10.1.2.3/32`, one address or range for each.
- `LIGHTPANDA_DISABLE_TELEMETRY=true`: Lightpanda sends usage data otherwise.
- The CDP port is for dc alone: publish it on no address another can reach (no `-p`, or `-p 127.0.0.1:9222:9222`),
  since whoever reaches it drives a browser inside your network.

**The image ships it**, so a deployment adds only the browsers and these keys: without `uses browser 1` in a
specification it does nothing. A [compose setup](../examples/README.md#a-crawl-through-a-browser) runs dc with two
browsers.

Its tests that need a real browser run against a Lightpanda the environment names, and are skipped without
`DC_BROWSER_ENDPOINT`. `DC_BROWSER_SITE_HOST` is the name the browser reaches the test's site by
(`host.docker.internal`, the default) and `DC_BROWSER_SITE_BIND` the address the site listens on (`127.0.0.1`, the
default). On Docker Desktop, where `host.docker.internal` is `192.168.65.254`:

```sh
docker run -d --rm --name dc-lightpanda -e LIGHTPANDA_DISABLE_TELEMETRY=true -p 127.0.0.1:9222:9222 \
  lightpanda/browser:1.0.7@sha256:7572ed0f6b9e40082bccdc9b7a5d70958f2fb4ab84741419271e1d45919fbc28 \
  /bin/lightpanda serve --host 0.0.0.0 --port 9222 --block-private-networks --block-cidrs -192.168.65.254/32
DC_BROWSER_ENDPOINT=ws://127.0.0.1:9222/ ./mvnw verify -pl data-collector-fetcher-browser -am
docker stop dc-lightpanda
```

#### Chromium, for journeys

A [journey](language/journey.md) runs in a Chromium of its own, from the `chromedp/headless-shell` image pinned by its
digest and unchanged, never in dc's image. The image is built by the chromedp project, not by Chromium's own; the
digest is what holds it ([A journey's session](architecture.md#a-journeys-session-in-chromium)). dc
uses each browser once: when a session ends it closes the browser, whose process ends, and the orchestrator starts a
fresh one. So:

- Run each browser with `restart: always` (compose) or as a Deployment, one endpoint each. Docker waits longer before
  each restart of a container that ran less than ten seconds (from 100 ms, doubling), and Kubernetes backs off a
  container that exits often: runs of journeys in quick succession wait for it. More browsers, each an endpoint of
  `data.collector.browser.chromium.endpoints`, take more sessions at once and wait less.
- Put the browser on a network of its own that reaches nothing but the egress proxy (compose: `internal: true`), and
  publish its port nowhere: CDP has no authentication, and whoever reaches it drives the browser. dc reaches it by
  name; Chromium answers only a `Host` that is an address, so dc connects to the address the name resolves to.
- The egress proxy is the session's only way out, and dc sets it on each session's browser context
  (`data.collector.browser.chromium.egress-proxy`). It allows the hosts the journeys go to, the source and its identity
  providers (a bank's BankID, an OIDC issuer), and refuses loopback, private, link-local, shared and metadata
  addresses whatever name leads there; it logs no URL. The [compose setup](../examples/README.md#a-journey-through-a-browser)
  has one (Squid, `ubuntu/squid:7.2-26.04_stable`, `egress/squid.conf`). Start the browser with
  `--proxy-server` of the same proxy and `--force-webrtc-ip-handling-policy=disable_non_proxied_udp`, so its own
  traffic and WebRTC do not go around it.
- List the origins of each journey in `data.collector.journey.allowed-origins`, as the proxy lists their hosts: dc
  refuses a journey that opens or waits for another origin before a browser opens. A journey that gives a login its
  session (`auth name from journey`) or types a secret runs only to an encrypted topic: set `rawdata.encryption.keys`
  ([Encryption](#encryption)), or the run is refused (`journey.not-encrypted`).
- A secret a journey types (`type ... from secret 'name'`) is read with the worker's secrets provider
  (`data.collector.secrets.*`) and bound to the origins of the pages it may be typed into, as every `secret '...'` is:
  `data.collector.credentials.<name>.origins`. A secret bound to none refuses the run before anything is sent; one bound
  to other origins is not typed, and the run fails. It is held in guarded memory for its step, with a workspace of a few
  hundred bytes more, which secrets-client locks: the memory dc may lock (`ulimit -l`) holds them
  ([A typed secret](architecture.md#a-typed-secret)).

```sh
docker run -d --name chromium --network browser --restart always \
  chromedp/headless-shell:159.0.8154.59@sha256:fe9b51771f64909f53ecc9386f2b459ffc671a829f780d8d55ae2b898ab2291f \
  --proxy-server=http://egress:3128 '--proxy-bypass-list=<-loopback>' \
  --force-webrtc-ip-handling-policy=disable_non_proxied_udp --disable-background-networking
```

`ChromiumTest` runs against a Chromium behind its egress proxy, and is skipped without `DC_CHROMIUM_ENDPOINT` (the
DevTools server, `http://127.0.0.1:9223`, published at a fixed port, which a restart keeps); `DC_CHROMIUM_EGRESS` is
the proxy as the browser reaches it (`http://egress:3128`, the default). CI's step Chromium shows how to start both.

### Secrets in logs, messages and health

dc keeps secrets out of its logs, exception messages, `/health` and message manifests:

- **Secret headers** keep their names; their values become `****`. A header is secret when it is `Authorization`,
  `Proxy-Authorization`, `Cookie` or `Set-Cookie`, when its name contains `key`, `token`, `secret`, `signature` or
  `password` (any case), when `data.collector.secret-headers` names it, when a login (`auth`) of the
  specification gives it, or when a signer (`signed by`) of the specification adds it. This applies to the request and response headers in `manifest.json`, in the message of a
  failed HTTP status, and to the source's headers on `/health`.
- **A login** (`auth`) keeps its `next` values to itself: no function, log or message gets them, and the headers it
  gives are secret headers.
- **Credentials go only to the hosts they are for**: the source's headers (or the worker's in their place) and its
  signer to the origin of the source's URL, a login's headers to that origin and to those the login lists with `for`;
  a request with a login to another origin fails before it is sent
  ([Where credentials go](language/api.md#where-credentials-go)). An `oauth` login's bundle, key or client secret goes
  only to an issuer `data.collector.credentials.<name>.issuers` binds it to, and its client secret only as
  `Authorization: Basic` to the token endpoint. The client certificate of a bundle is offered to any server that asks
  for one; it is not a secret.
- **A secret** (`secret 'name'`) goes only to the origins `data.collector.credentials.<name>.origins` binds it to: a
  specification that names a secret bound to no origin is refused when its run starts, before anything is sent, and
  a request that reads a secret, directly, through a name that holds one or is made of one, or through an argument of
  a call, fails before it is sent when its origin is not bound ("The secret <name> may not go to <origin>"); a
  login's own requests and the headers a login gives are checked so too. A name bound to issuers only is a login's
  credential, which `secret` cannot read. A secret is secret wherever it goes: a parameter whose default reads one,
  and a header or an argument that reads one, is secret whatever its name; it is never written to the stream, a page
  mark, a query, a topic, a content key or a state value, nor into the source's URL, an issuer or an origin, and a
  dry run shows `****` in its place and reads no secret. A redirect carries a secret only to an origin it is bound to:
  a header that reads one is left out of a hop to another origin, and a hop whose body or URL would carry one there
  fails before it is sent ([Redirects](language/api.md#redirects)).
- **A token endpoint's error** is logged at `WARN` with its status, its `error` code and its `error_description`, every
  value the token request sent (the grant, the assertion, the client secret) masked out of the description; the run's
  failure holds the status and the code only.
- **A signer** (`signed by`): its arguments and the names they read are secret everywhere, and a signer that fails is
  told by its name and the class of what it threw, never its message.
- **URLs** in logs and messages keep scheme, host, path and the names of query parameters; query values and user
  information become `****`, and the fragment is left out. What a secret name, a setting or a call wrote into a
  request's URL, in its path too, is `****` there, as in a dry run. The manifest keeps the URL as it was sent, but
  with `****` for what reads a secret (a `secret '...'`, a name that holds one, a call that reads one); a redirect from
  such a URL is given by its origin alone. A header value or a URL the HTTP client refuses is named by the header, or by the reason and the
  place in the URL, never by its value.
- **The server's token** is never in dc's configuration: it is a secret, read at start ([The server's
  token](#the-servers-token)), so what workers and plug-ins are given of the configuration holds no secret.
- **Bodies and documents** are given by their length and content type, never their content: a failed HTTP status, a
  failed jq, XPath or regular expression query, and a retry. The body of a failed HTTP
  status is logged at `DEBUG` by `io.descoped.dc.core.engine.Acceptance`, for an operator who turns
  that logger on. A token endpoint's error body can echo the credentials it was sent: turn that logger on only where
  such a log may hold them. The message of a query language's engine or parser (jq, Jackson, the JDK's XML parsers,
  jsoup), which can quote a value of the document, is never shown or logged: a failure gives the parser's exception by
  its class and its line and column only, and not as its cause.
- **A value that fails** (a name that holds nothing, a setting that is not set, a call that gives nothing or
  throws) is told by its field and its name, setting or function only, never a value, and a function's own message
  is not kept; a parameter whose default reads a setting, and a header that reads a setting or such a parameter, is
  secret whatever its name. The `debug` setting of a task masks the values of
  names that are secret, as for headers. A value a task gives a parameter (`PUT /tasks?name=value`) is not logged,
  and a message about it names the parameter and its type, never the value.
- **Configuration values** are masked on `/health`.
- **A dry run** (`POST /specifications/dry-run`) answers with the values of secret headers, and of arguments, `next`
  values and state whose names are secret, as `****`, and the URL of a request with each name that is secret, each
  setting and each call as `****`. It runs no login, and gives each header of a login as `****`; it calls no signer,
  and gives each header a signer adds as `****`. It reads none of the
  server's configuration as a setting, so no
  configuration value reaches its answer, and it logs nothing of its body, the text, a parameter's or an argument's
  value.

### Client certificate settings

See [Client certificates](#client-certificates).

| Key | Code default | Meaning |
|---|---|---|
| `data.collector.certs.directory` | not set | Directory scanned for certificate bundles when a task starts. When it is not set nothing is scanned, and a specification that names a bundle is refused. Not used when `data.collector.sslBundle.secrets.provider` is set. |
| `data.collector.sslBundle.secrets.provider` | not set | The secrets-client provider that one bundle is read from instead of the directory: `mounted`, `google-secret-manager`, `aws-secrets-manager` or `safe-configuration`. |
| `data.collector.sslBundle.secrets.*` | not set | The provider's own keys, each given to it with `data.collector.sslBundle.` taken off: `data.collector.sslBundle.secrets.project-id` is the provider's `secrets.project-id`. See [Secret stores](#secret-stores). |
| `data.collector.sslBundle.type` | not set, required | `pem` (any case) or another value, which means a PKCS#12 archive (`p12` in the examples). |
| `data.collector.sslBundle.name` | not set | Name of the bundle. A specification selects it by this name. |
| `data.collector.sslBundle.publicCertificate` | not set | `pem`: name of the secret with the certificate. |
| `data.collector.sslBundle.privateCertificate` | not set | `pem`: name of the secret with the private key. |
| `data.collector.sslBundle.archiveCertificate` | not set | PKCS#12: name of the secret with the archive. |
| `data.collector.sslBundle.passphrase` | not set | Name of the secret with the passphrase. |
| `data.collector.sslBundle.trustCertificates` | not set | Name of the secret with the bundle's trust anchors: CA certificates in PEM, for servers whose chain is not in the JDK's `cacerts`. Not set: `cacerts` only. Set, with the secret missing or empty: the bundle is not created. |

### Secret and credential settings

A specification reads a secret with `secret 'name'`, and an `oauth` login names its key, client secret or refresh
token with `client key "name"`, `client secret "name"` or `grant refresh token "name"`
([auth 1](language/auth.md#the-client)): each is read from the worker's secrets provider, into guarded memory. A
secret and a key are read when a request is made with them, and closed when the text is copied into the request or the
signature is made; a login's client secret and refresh token are held there until the login ends. Every named
credential is bound by the operator, and fails closed without a binding: a secret to the
origins of the requests it may go into (`.origins`), a signer's key to the origins of the requests it may sign
(`.origins`), a login's credential to the issuers it may go to (`.issuers`). The text of a secret then lives in the
request being sent (its URL, a header or its body) until the request is done with, and on the Java heap longer than
that where Java cannot wipe it ([Secrets in memory](architecture.md#secrets-in-memory)); it never reaches a variable of the run, the stream, a page mark, a query, a log or a dry run's
answer (which shows `****`). A key is read again for each signature and closed when it is made. The secrets client is
opened at a run's first read and closed when the run ends. dc writes to the provider only the refresh token an issuer
rotated, as a new version of its secret, before the new access token is used; a login with the refresh token grant
needs a provider that can write (`safe-configuration`, `google-secret-manager`, `aws-secrets-manager`, with the right
to add a version), and is refused on `mounted`. To prove the provider can write, dc writes the version it holds back
once per server start, for each provider and refresh token, at the first run that holds it; a check in the secrets
client of whether a provider can write would replace that write
([The refresh token grant](language/auth.md#the-refresh-token-grant)).

| Key | Code default | Meaning |
|---|---|---|
| `data.collector.secrets.provider` | not set | The secrets-client provider the secrets of specifications are read from: `mounted`, `google-secret-manager`, `aws-secrets-manager` or `safe-configuration`. Not set: a specification that names a secret fails when it reads it ("the worker has no secrets provider"). |
| `data.collector.secrets.*` | not set | The provider's own keys, each given to it with `data.collector.` taken off: `data.collector.secrets.mounted.directory` is the provider's `secrets.mounted.directory`. See [Secret stores](#secret-stores). `mounted` holds a secret exactly, a PEM key with its line breaks too; `safe-configuration` holds one line each, so a key there is a JWK or a PEM on one line. |
| `data.collector.credentials.<name>.issuers` | not set | The issuers, separated by commas or spaces and each written as a login writes it, that the credential of the name (a certificate bundle, a key, a client secret or a refresh token an `oauth` login names) may go to. A login whose issuer is not listed for its credential, or whose credential has no such key, fails its run before anything is sent ([Credentials bound to issuers](language/auth.md#credentials-bound-to-issuers)). A name bound to issuers only is no value: `secret` cannot read it. |
| `data.collector.credentials.<name>.origins` | not set | The origins (scheme, host and an optional port, `https://api.example.no:8443`), separated by commas or spaces, of the requests the secret of the name may go into as a value (`secret 'name'`): in their URL, a header or the body. A specification that names a secret without this key is refused when its run starts, naming where the secret is and its name; a request that reads the secret and goes to another origin fails before it is sent. The same key binds a key a signer's argument of the type `key` names to the origins of the requests it may sign: a key without it, or bound to issuers only, refuses the run, and a request to another origin fails before it is signed ([Signers](language/api.md#signers)). An entry that is not an origin fails the worker when it is made ([the core](language/core.md#values)). |

### Integrity check and recovery settings

| Key | Code default | Meaning |
|---|---|---|
| `data.collector.integrityCheck.database.location` | `<working directory>/lmdb` | Where the LMDB indexes live. Not set or empty: `<working directory>/lmdb`. Starting with `./`, `.\` or `.`: `<working directory>/<rest of the value>/lmdb`. Anything else: the path as given. The image sets `/var/lib/dc/lmdb`; its working directory cannot be written, so give an absolute path there. |
| `data.collector.integrityCheck.dbSizeInMb` | `50` | LMDB map size of each topic's index, in MB. The size in bytes is computed as a Java `int`, so values from 2048 up overflow. |
| `data.collector.integrityCheck.consumer.timeoutInSeconds` | `15` | How long the check waits for the next message before it ends. |

### Rawdata dump

A service that writes a topic's content to files. It is registered only when it is enabled at start-up.

| Key | Code default | Meaning |
|---|---|---|
| `data.collector.rawdata.dump.enabled` | `false` | `true` starts the service. |
| `data.collector.rawdata.dump.location` | not set; the image sets `/var/lib/dc/storage` | Target directory. Not set: the service logs a warning and does not start. Empty: `./storage`, which the image's working directory cannot hold. |
| `data.collector.rawdata.dump.topic` | not set | The topic to read, a topic name. Not set or not a topic name: the service logs a warning and does not start. The service reads it until the server stops. |

Each message is written to `<location>/<topic>/<position>/<content key><extension>`, where the extension comes from
the detected media type (`.json`, `.xml`, or the subtype Apache Tika reports). The position and the content key come
from the source's data, so each is written as one file name: characters other than letters, digits and `. - * _` are
percent-encoded (a position `a/b` is the directory `a%2Fb`), and `.` and `..` become `%2E` and `%2E%2E`.

## The Docker image

`data-collector-server/Dockerfile` builds the server image in three variants, from the jars Maven has built:

| Variant | Target | Base | For |
|---|---|---|---|
| regular | `regular` (the default) | distroless Debian 13 with OpenSSL 3 and busybox (`sh`, `ls`, `ps`, `wget`, ...) | looking around in a running container |
| distroless | `distroless` | distroless Debian 13 with OpenSSL 3, no shell and no program but `java` | production |
| debug | `debug` | as regular, with the JDK's diagnostic tools and modules | `jcmd`, `jstack`, `jmap`, `jstat`, `jhsdb`, JFR, heap dumps, remote JMX and a remote debugger |

All three hold the same server and configuration. None turns JMX, a debugger or any other remote access on; that is
done with `JAVA_TOOL_OPTIONS` (see [JMX and VisualVM](#jmx-and-visualvm)). The working directory cannot be written, so
give a heap dump, a thread dump or a flight recording a path under `/var/lib/dc` or `/tmp`
(`jcmd 1 GC.heap_dump /tmp/dc.hprof`, `-XX:+HeapDumpOnOutOfMemoryError -XX:HeapDumpPath=/var/lib/dc`).

| | |
|---|---|
| Java runtime | Temurin 27, linked with `jlink` to the JDK modules the server and its libraries use (found by `jdeps` and by the modules' descriptors), plus `jdk.charsets`, `jdk.localedata` and [the modules for plug-ins](sdk.md#the-modules-of-the-jdk). The debug image adds `java.instrument` and the modules of the diagnostic tools. In `/opt/java`. |
| Platforms | `linux/amd64`, `linux/arm64` (glibc, for the native libraries of jffi and lmdbjava) |
| Native libraries | OpenSSL 3 (`libssl.so.3`, `libcrypto.so.3`), from the distroless `base` images (not `base-nossl`): the `google-secret-manager` and `aws-secrets-manager` providers of the secrets client speak TLS and sign through it (see [Secret stores](#secret-stores)) |
| Secret stores | the secrets-client providers `mounted`, `google-secret-manager`, `aws-secrets-manager` and `safe-configuration` |
| User | `dc`, uid 10001, group `dc` (gid 10001). Its home, the data directory `/var/lib/dc`, and `/rawdata` belong to `10001:0` and the group can write them, so any `--user` in group 0 can run the server and write them. |
| What the server runs | Everything under `/opt/dc` belongs to root and only root can write it (directories 755, files 644): the server cannot change its jars, its arguments, its defaults or its plug-ins. |
| Working directory | `/opt/dc` (`DC_HOME`), which the server cannot write: writing a file named by a relative path, in a setting or an option of the JVM, fails |
| Ports | `9990` (HTTP, `http.port`), `9992` (JMX, only when turned on) |
| Volumes | `/conf` (configuration files), `/certs` (certificate bundles). `/rawdata` exists and is writable but is not a declared volume, and no key the code reads points at it by default. `/var/lib/dc` is not a declared volume either: mount one to keep the indexes and the store of host state when the container is replaced. |
| Entrypoint | `java @/opt/dc/java.args` (`docker/java.args`). `java` is the process of the container, so `docker stop` reaches it. The image's second command checks specification files: `--entrypoint java` with `@/opt/dc/check.args` (see [Checking a specification file](#checking-a-specification-file)). |
| Health check | none in the image; whoever runs it asks `/health/ready` (see [REST API](rest-api.md)) |

Every base image is named by its digest, and Renovate moves the digests; the Temurin version is raised by hand with
the Java baseline.

Files in the image:

| Path | Content |
|---|---|
| `/opt/dc/lib` | jars on the module path |
| `/opt/dc/classpath` | jars on the class path |
| `/opt/dc/java.args` | the arguments of `java` (below) |
| `/opt/dc/check.args` | the arguments of `java` for the check of specification files (see [Checking a specification file](#checking-a-specification-file)) |
| `/opt/dc/log4j2-logstash.xml` | the JSON log configuration (see [Logging](#logging)) |
| `/opt/dc/application-defaults.properties` | the image's own defaults: `data.collector.plugins.dir=/opt/dc/plugins`, `data.collector.integrityCheck.database.location=/var/lib/dc/lmdb`, `data.collector.rawdata.dump.location=/var/lib/dc/storage` |
| `/opt/dc/plugins` | the folder of the plug-ins, empty and owned by root (see [Installing a plug-in](sdk.md#installing-a-plug-in)) |
| `/var/lib/dc/application.log` | the log file of the default log configuration (`LOG4J_FILE`), written at run time |
| `/var/lib/dc/lmdb` | the integrity check indexes and the store of host state, written at run time |
| `/var/lib/dc/storage` | the rawdata dump, when it is enabled |

### Environment variables

| Variable | Default | Meaning |
|---|---|---|
| `JAVA_TOOL_OPTIONS` | not set | Options of the JVM and system properties, for example `-Xmx2g`, `-Dhttp.port=9991`, `-Dhttps.proxyHost=proxy -Dhttps.proxyPort=3128` or `-Dlog4j2.configurationFile=/conf/log4j2.xml`. The JVM reads it itself and prints `Picked up JAVA_TOOL_OPTIONS: ...`. |
| `LOGBACK_CONFIGURATION_FILE` | not set | Read by `Server`, which sets the system property `log4j.configurationFile` from it. See [Logging](#logging) for its effect. |
| `LOG4J_LEVEL` | not set | Log level of `io.descoped.dc` and of the root logger in the shipped log configurations. |
| `LOG4J_FILE` | `/var/lib/dc/application.log` | The file of the default log configuration; without the variable, `application.log` in the working directory. |
| `DC_<key>` | | Configuration keys (see [Configuration sources](#configuration-sources)). |

### Module path and class path

The server is a named module, `io.descoped.dc.server`. At image build time, `docker/SplitModulePath.java` splits the
jars from `target/dependency` and the server jar the way Maven Surefire runs the tests: the module path gets the root
module, every module it requires (also `requires static` when the jar is there), and the modules that provide the
services these modules `use`; every other jar moves to the class path directory. It prints
`Module path: N jars, class path: M jars`.

`/opt/dc/java.args` starts the server like this:

```text
--enable-preview
-XX:+UseContainerSupport
-XX:+StartAttachListener
--enable-native-access=ALL-UNNAMED,io.descoped.safe
--sun-misc-unsafe-memory-access=allow
--add-opens java.base/java.nio=lmdbjava
--add-exports java.base/sun.nio.ch=lmdbjava
--add-reads io.descoped.dc.core=ALL-UNNAMED
--add-opens io.descoped.dc.core/io.descoped.dc.core=ALL-UNNAMED
--add-modules ALL-MODULE-PATH,ALL-SYSTEM
--module-path /opt/dc/lib
--class-path /opt/dc/classpath/*
--module io.descoped.dc.server/io.descoped.dc.server.Server
```

`--enable-preview` turns on JDK 27's preview features: dc is compiled with them, for structured concurrency
(`StructuredTaskScope`). A `java` that starts dc's jars without it cannot load the classes that use them.

`--enable-native-access` names the class path (`ALL-UNNAMED`: jffi loads its native library) and
`io.descoped.safe`, safe-buffers, in whose guarded native memory the secrets client and encryption-util keep secret
values, through the Foreign Function and Memory API. Without it, a secrets client refuses to start, and so does a server with encryption or a
certificate bundle from a secrets provider.

`--add-modules ALL-MODULE-PATH,ALL-SYSTEM` resolves every module on the module path and every module of the runtime,
so a plug-in, whose module layer lies above the server's, can require any of them.

No Java agent is loaded: the engine reports to its observers itself (see
[Architecture: metrics and monitoring](architecture.md#metrics-and-monitoring)).

`/opt/dc/check.args` runs the check of specification files with the same module path, class path and modules, so it
resolves the same modules as the server:

```text
--enable-preview
--enable-native-access=io.descoped.safe
--add-modules ALL-MODULE-PATH,ALL-SYSTEM
--module-path /opt/dc/lib
--class-path /opt/dc/classpath/*
--module io.descoped.dc.server/io.descoped.dc.server.CheckSpecifications
```

It leaves out what only a run needs: what lmdbjava and jffi are allowed, which the check never loads, core's access
to the class path, and the attach listener of `jcmd`.

### Building

From the root of the repository (`package` copies the server's runtime dependencies to
`data-collector-server/target/dependency`):

```sh
./mvnw -pl data-collector-server -am clean package -DskipTests
docker build -t data-collector data-collector-server                                 # regular
docker build -t data-collector:distroless --target distroless data-collector-server
docker build -t data-collector:debug --target debug data-collector-server
```

`data-collector-server/build-dev.sh` does the Maven build and builds the debug image as `data-collector:dev`, which the
`-dev` targets of `examples/` use. `data-collector-server/run-dev.sh` runs it on ports 9990 and 9992 of this machine
only, with JMX remote on 9992, the bearer token in `examples/.dc-secrets/bearer-token` (made the first time, as the
`examples/` Makefile does) and `data-collector-server/certs` on `/certs` as its certificate directory.

CI builds the three images on every build, checks a valid and a wrong specification file in each (see
[Checking a specification file](#checking-a-specification-file)), and starts each until it is ready; it pushes none.

### Releasing

A release is the three images on Docker Hub, `descoped/data-collector`, for `linux/amd64` and `linux/arm64`, with a
tag of the version and a release on GitHub. No jar is released: SNAPSHOT jars go to `https://maven.descoped.io/` from
CI, and nothing goes to Maven Central. A release is made with the owner's go-ahead only:

1. A pull request sets the version (`./mvnw versions:set -DnewVersion=X.Y.Z -DgenerateBackupPoms=false
   -DprocessAllModules=true`), sets `project.build.outputTimestamp` in the root POM to the time of the release, and
   gives the version's section in `CHANGELOG.md` its date (`## [X.Y.Z] - YYYY-MM-DD`). No dependency may be a SNAPSHOT.
2. When it is merged and CI has passed, the owner starts the release, and approves it in the
   environment `release`:

   ```sh
   gh workflow run release.yml -f version=X.Y.Z
   ```

   `.github/workflows/release.yml` checks all of the above before it publishes anything, then builds, pushes and signs
   the images (cosign, keyless), with an SBOM and the provenance of the build, and makes the tag and the GitHub
   release with the version's section of `CHANGELOG.md` as its notes. It is safe to run again until the tag exists.
3. A pull request moves the version to the next `-SNAPSHOT`.

| Tags | Image |
|---|---|
| `X.Y.Z`, `X.Y`, `X`, `latest` | regular |
| `X.Y.Z-distroless`, `X.Y-distroless`, `X-distroless`, `distroless` | distroless |
| `X.Y.Z-debug`, `X.Y-debug`, `X-debug`, `debug` | debug |

### Running

```sh
mkdir -p dc-secrets && openssl rand -hex 32 > dc-secrets/bearer-token   # once: the server's token
docker run -p 9990:9990 \
  -e DC_http.authentication.secrets.provider=mounted \
  -e DC_http.authentication.secrets.mounted.directory=/dc-secrets \
  -e DC_http.authentication.bearer.secret=bearer-token \
  -v "$PWD/dc-secrets:/dc-secrets:ro" \
  -v "$PWD/conf:/conf" \
  -v "$PWD/certs:/certs" \
  descoped/data-collector:MAJOR.MINOR.PATCH
```

The server does not start without its token: a secret of at least 32 bytes that `http.authentication.bearer.secret`
names and the secrets client reads, here the file `dc-secrets/bearer-token` through the provider `mounted`
([The server's token](#the-servers-token)). `conf` may set the same three keys instead; the token itself is never a
value of the configuration.

Put `application.properties` (and optionally `application-defaults.properties` and
`application-override.properties`) in `conf`. Mount a directory for whatever the content store writes (the examples
mount one on `/target`), and one for `data.collector.integrityCheck.database.location` if the indexes and the store of
host state (blocks, and what the host limiter learned) should outlive the container.

With the `filesystem`, `gcs` or `s3` provider, the mount that holds `local-temp-folder` must be durable, persistent storage,
such as an AWS EBS volume, a GCE persistent disk or a Kubernetes `PersistentVolume`. On EC2 instance store, the
container's writable layer, `emptyDir` or `tmpfs`, a crash or a replaced instance silently loses publishes that were
not uploaded yet. Even on durable storage, a host crash can lose up to `avro-file.sync.interval` bytes per topic (see
[Content store](#content-store)).

### Checking a specification file

The image checks specification files without starting a server: each file is read as `PUT /tasks` reads its body and
checked as `POST /specifications/validate` checks it (see [REST API](rest-api.md#post-specificationsvalidate)). The
command is `java` with `/opt/dc/check.args` and the paths of the files in the container, so it works in all three
variants, the distroless one too, which has no shell:

```sh
docker run --rm --volume "$PWD/spec.dc:/spec.dc:ro" --entrypoint java \
  descoped/data-collector:MAJOR.MINOR.PATCH @/opt/dc/check.args /spec.dc
```

It prints one line on standard output for each diagnostic, the file's path first, and after the address, the field
and the range, where the diagnostic is in the file (`at <path>:<line>:<column>`) when that is known, as the answer of
`POST /specifications/validate` gives it (see [the diagnostic object](rest-api.md#the-diagnostic-object)); or one line
that says the file is valid when it has none. A line break in a diagnostic's message is written as `\n`, so each
diagnostic is one line. Several files are checked in the order given. In an image with a provider of functions
`sign` that gives the function `hmac` only:

```text
/spec.dc: valid
/wrong.dc: WARNING check.unreachable-function unused at /wrong.dc:11:3: No call path from the start function enheter-page reaches the function unused, so it never runs
/wrong.dc: ERROR function.unknown enheter-page (url) [96-113] at /wrong.dc:5:20: The call sign.md5 names a function the provider sign does not give: it has hmac
```

| Exit status | When |
|---|---|
| `0` | No file has an error (a file with warnings only prints them). |
| `1` | A file has an error diagnostic, also a mistake of its text (`syntax.*`, `spec.*`, `model.*`) or an empty file (`specification.empty`). |
| `2` | A wrong call: no file named, a file that does not exist, is not a file or cannot be read, or a plug-in that cannot be installed. One line on standard error says which (or how to call it), nothing is printed on standard output, and no file is checked. |
| `3` | The check itself failed on a file, which is a defect of dc and not of the file. One line on standard error names the file and the kind of failure; the files after it are not checked. |

A line break in a message is printed as `\n` or `\r`, and any other control character of the file as `\uXXXX`, so
each diagnostic is one line of printable text.

It installs the plug-ins the server would ([Installing a plug-in](sdk.md#installing-a-plug-in)), so a specification that
uses a plug-in's feature is checked as the server checks it: mount the plug-ins on `/opt/dc/plugins` as for the server.
It reads the configuration's sources for the folder of the plug-ins alone. It starts no server, needs no bearer token,
opens no port, no topic and no connection, and loads no content store. It prints nothing of a file beyond what a diagnostic's message shows,
as the endpoint does. Its log goes to standard error, warnings and errors only, whatever `JAVA_TOOL_OPTIONS` names as
the log configuration (see [Logging](#logging)).

## Running without Docker

`data-collector-server/build-and-run.sh` builds the server, copies the server jar into `target/dependency`, splits the
jars into `target/dependency` (module path) and `target/classpath` (class path) with `docker/SplitModulePath.java`,
and starts `io.descoped.dc.server.Server` in the foreground. It must be run from `data-collector-server`. With
`ENABLE_JMX_REMOTE_DEBUGGING=true` it opens JMX remote on port 9992. It runs `java` with the arguments of
`docker/java.args` (below) and this build's paths, without `-XX:+UseContainerSupport`, which only a JVM on Linux knows.
It has no plug-ins unless `data.collector.plugins.dir` names a folder (for example `-Ddata.collector.plugins.dir=...`
in `JAVA_TOOL_OPTIONS`).

Unless the environment names the server's token (`DC_http.authentication.bearer.secret`), the script gives the server
the one the examples use, the secret file `examples/.dc-secrets/bearer-token`, which it makes the first time, as the
`examples/` Makefile does: the folder and the file readable by all, as a container's user (10001) must read them
([The server's token](#the-servers-token)).

The working directory is `data-collector-server`, so the log file is `data-collector-server/application.log` and the
indexes go to `data-collector-server/lmdb`. Without `/conf`, the class path defaults apply: port 9990,
`content.stream.connector=rawdata`, `rawdata.client.provider=memory`.

## Logging

The server logs through SLF4J to log4j2. `java.util.logging` is bridged to SLF4J at start-up.

The default configuration is `log4j2.xml` in the server jar:

| Logger | Level | Appenders |
|---|---|---|
| `io.descoped.dc` | system property `log4j2.level`, else environment variable `LOG4J_LEVEL`, else `INFO` | console, file |
| `io.descoped.rawdata` | `INFO` | console, file |
| root | system property `log4j2.level`, else `LOG4J_LEVEL`, else `INFO` | console, file |

The console appender writes a pattern with ANSI colours (`HH:mm:ss.SSS [thread] LEVEL logger - message`); the file
appender writes the same pattern to the file the environment variable `LOG4J_FILE` names, else `application.log` in the
working directory. The image sets it to `/var/lib/dc/application.log`.

`/opt/dc/log4j2-logstash.xml` (from `src/main/resources/log4j2-logstash.xml`) writes every event to the console as one
compact JSON object per line (log4j2 `JsonLayout`, with the MDC, `timeMillis` and a field `timeZone` with the value
`UTC`). It has the same loggers and levels, without the file appender.

To select a configuration file, set the log4j2 system property in `JAVA_TOOL_OPTIONS`:

```sh
docker run -v "$PWD/dc-secrets:/dc-secrets:ro" -e DC_http.authentication.secrets.provider=mounted \
  -e DC_http.authentication.secrets.mounted.directory=/dc-secrets -e DC_http.authentication.bearer.secret=bearer-token \
  -e 'JAVA_TOOL_OPTIONS=-Dlog4j2.configurationFile=/opt/dc/log4j2-logstash.xml' -p 9990:9990 data-collector:dev
```

The check of specification files (see [Checking a specification file](#checking-a-specification-file)) uses
`log4j2-check.xml` in the server jar instead, whatever the system property says: warnings and errors, on standard
error only, and no file. Its standard output holds its result.

`Server.main` also reads `LOGBACK_CONFIGURATION_FILE` and sets the system property `log4j.configurationFile` from it.
log4j2 is initialised before that, by the static logger of `Server`, and reads that property only when it initialises,
so setting `LOGBACK_CONFIGURATION_FILE` does not change the configuration in use. The `filesystem` and
`filesystem-secrets` Compose files of `examples/` pass `-Dlog4j2.configurationFile=/conf/log4j2.xml` in
`JAVA_TOOL_OPTIONS` instead.

## Metrics and profiling

### Prometheus

`GET /metrics` returns the default Prometheus registry in the text format ([REST API](rest-api.md#metrics)). Counters
are written with the suffix `_total`; histograms as `_bucket`, `_count` and `_sum`, with the buckets 0.005 to 10
seconds of 2.x.

| Metric | Type | Labels | Meaning |
|---|---|---|---|
| `dc_application_since` | gauge | | Server start, in epoch milliseconds |
| `dc_application_uptime` | gauge | | Time since the server started, in milliseconds, read at each scrape |
| `dc_client_request_started` | counter | `location` | HTTP requests started |
| `dc_client_request_completed` | counter | `location`, `statusCode`, `emptyResponse` | HTTP requests that returned (`statusCode` `-1` when there was no response) |
| `dc_client_request_failure` | counter | `location` | HTTP requests that threw |
| `dc_client_request_duration` | histogram | `location` | HTTP request duration in seconds |
| `dc_content_stream_pagination_page_publish_count` | counter | `topic` | Pages written to the content stream |
| `dc_content_stream_pagination_page_publish_duration` | histogram | `topic` | Time to write a page |
| `dc_content_stream_buffer_pagination_entry_count` | counter | `topic` | Page entries buffered |
| `dc_content_stream_buffer_entry_document_count` | counter | `topic` | Entry documents buffered |
| `dc_content_stream_pagination_entry_publish_position_count` | counter | `topic` | Positions published |
| `dc_content_stream_pagination_entry_publish_position_duration` | histogram | `topic` | Time to publish positions |
| `dc_client_request_retry` | counter | `location` | HTTP requests tried again after a failure |
| `dc_worker_started` | counter | `specification` | Tasks started |
| `dc_worker_finished` | counter | `specification`, `status` | Tasks finished: `COMPLETED`, `CANCELED` or `FAILED` |
| `dc_pagination_page` | counter | `node` | Pages completed by feeds, by the feed's id |
| `dc_parallel_entry` | counter | | Items whose steps started |
| `dc_host_limit` | gauge | `host` | The most requests at once to a host, which the server's tasks share |
| `dc_host_in_flight` | gauge | `host` | Requests in flight to the host |
| `dc_host_spacing_seconds` | gauge | `host` | The time between two starts of requests to the host |
| `dc_host_limit_cut` | counter | `host` | Cuts of the most requests at once, each made by an answer of the host |
| `dc_host_pause` | counter | `host` | Pauses of the host, as its `Retry-After` asked |
| `dc_host_block` | counter | `host` | Blocks of dc by the host |
| `dc_host_retry_refused` | counter | `host` | Failed requests not tried again: the host's retry budget was spent, or it blocked dc |

`location` is the scheme, host and port (when not 80 or 443) of the request URL, for example
`https://data.brreg.no`. Unless `prometheus.defaultExports.disabled=true`, the JVM and process metrics of the
Prometheus Java client (`JvmMetrics` of client_java 1.x) are registered as well.

`examples/docker-compose-postgres.yml` runs Prometheus (port 9090, `examples/prometheus.yml`, which scrapes
`data-collector-postgres:9990` every 15 seconds) and Grafana (port 3000).

### JMX and VisualVM

No image turns JMX remote on. To turn it on, give the JVM these options in `JAVA_TOOL_OPTIONS`
(`data-collector-server/run-dev.sh` does; the debug image has the modules for it, and the regular and distroless
images do not):

```text
-Dcom.sun.management.jmxremote=true
-Dcom.sun.management.jmxremote.port=9992
-Dcom.sun.management.jmxremote.rmi.port=9992
-Dcom.sun.management.jmxremote.ssl=false
-Dcom.sun.management.jmxremote.authenticate=false
-Dcom.sun.management.jmxremote.local.only=false
-Djava.rmi.server.hostname=localhost
```

JMX then has no authentication and no TLS: anyone who reaches port 9992 can use it, so publish the port on this
machine only (`-p 127.0.0.1:9992:9992`).

To profile with [VisualVM](https://visualvm.github.io/):

1. Build the dev image (`data-collector-server/build-dev.sh`, or `make build-data-collector-dev-image` in `examples/`)
   and start it with `data-collector-server/run-dev.sh`.
2. In VisualVM, add a JMX connection to `localhost:9992`.
3. Submit a task, for example `make collect-enheter-test` in `examples/`.

Without Docker, run `ENABLE_JMX_REMOTE_DEBUGGING=true ./build-and-run.sh` in `data-collector-server`, or start
`io.descoped.dc.server.Server` from an IDE with VisualVM attached.

## Integrity check and recovery

Both are driven over HTTP; the endpoints are in [REST API: integrity check](rest-api.md#integrity-check) and
[REST API: recovery](rest-api.md#recovery).

### Integrity check

`PUT /check-integrity/{topic}` deletes `<location>/<topic>` if it exists, opens a new LMDB environment there, and
reads the topic through the server's content store from its first message. It stores one key per message: the position
and the message id (UUIDv7). It ends when it reads the topic's last message (found by its id, so a last position that
also occurs earlier does not end it there), when no message arrives within
`data.collector.integrityCheck.consumer.timeoutInSeconds`, or when it is stopped with `DELETE`. It then writes:

| File | Content |
|---|---|
| `<location>/<topic>/report/<UUIDv7>.json` | JSON array: one object per position that occurs more than once, mapping the position to its message ids in time order |
| `<location>/<topic>/report/summary.json` | the summary |
| `<location>/<topic>/report/<topic>.json` | the summary with the duplicates, written on the first `GET /check-integrity/{topic}/full` |

`<location>` is `data.collector.integrityCheck.database.location` ([reference](#integrity-check-and-recovery-settings)); in
the image, by default, `/var/lib/dc/lmdb`, inside the container. The topic is used as a directory name as it is given in
the path. One check per topic runs at a time; checks of different topics run in parallel, each on a thread of its own
(`dc-integrity-check-<topic>`).
The server keeps checks started since it started in memory; after a restart, only their directories are listed.

### Recovery

Recovery copies a topic to a new topic up to the first duplicated position that its index identifies (the rule is in
[REST API: recovery](rest-api.md#recovery)). Run an integrity check of the source topic first. The target topic is
written through a second content store, built from the same configuration with these changes:

- every `rawdata.encryption.*` key is removed, so encrypted messages are copied as they are, without being encrypted
  again.
- `local-temp-folder`, when set, gets the suffix `-recovery`.

After the copy, recovery reads the target topic from the time of the last copied message and writes what it finds to
`<location>/<target>/report/tail-report.json`.

## PostgreSQL

The rawdata-client `postgres` provider stores topics in PostgreSQL. The examples use PostgreSQL 18.

`examples/docker-compose-postgres.yml` (`make start-postgres`, `make start-postgres-dev`) runs, each port published on
127.0.0.1 only:

| Service | Image | Host port | Notes |
|---|---|---|---|
| `dc-postgres-db` | `postgres:18.7-alpine` | 15432 | `POSTGRES_PASSWORD=postgres`, health check `pg_isready -U postgres`, volume `dc-postgres-test` on `/var/lib/postgresql`, `profile/postgres/init-db-and-user.sql` mounted as `/docker-entrypoint-initdb.d/init.sql` |
| `data-collector-postgres` | `$DC_IMAGE` | 9990, 9992 | profile `postgres`; starts after the database container |
| `dc-adminer` | `adminer:6.3.0` | 8980 | web database client; `make open-postgres-adminer` opens it |
| `prom` | `prom/prometheus:v3.16.0` | 9090 | scrapes the server |
| `grafana` | `grafana/grafana:13.3.1` | 3000 | |

`init-db-and-user.sql` creates the role and database the profile uses:

```sql
CREATE USER rdc WITH PASSWORD 'rdc';
CREATE DATABASE rdc OWNER rdc;
GRANT ALL PRIVILEGES ON DATABASE rdc TO rdc;
```

The PostgreSQL image runs it when it initialises an empty data volume. To run it against a running container, use
`examples/profile/postgres/docker-postgres-init-db.bash`. The rawdata-client provider creates its registry of topics
in the schema when the server starts, and each topic's tables (`rawdata_<n>_message`, `_content`, `_metadata`) at the
topic's first write; that needs `CREATE` on the schema, which the database's owner has. A role that only reads needs
`USAGE` on the schema and `SELECT` on the tables. If another role owns the registry, a writer needs `SELECT`,
`INSERT` and `UPDATE` on `rawdata_topic`.

The profile's connection keys (rawdata-client):

```properties
rawdata.client.provider=postgres
postgres.driver.host=dc-postgres-db
postgres.driver.port=5432
postgres.driver.user=rdc
postgres.driver.password=rdc
postgres.driver.database=rdc
rawdata.postgres.consumer.prefetch-size=100
rawdata.postgres.consumer.prefetch-poll-interval-when-empty=1000
```

Further keys of the provider:

| Key | Default | Use |
|---|---|---|
| `postgres.schema` | `public` | The schema of the topics (it must exist). A schema per class of data keeps topics of different sensitivity under different grants: run a server per class, each with its own role. |
| `postgres.driver.ssl-mode` | `prefer` | Use `verify-full` with a database across a network: only it verifies both the server's certificate and its host name, as dc verifies every other TLS connection. `prefer` also connects without TLS. |
| `postgres.driver.ssl-root-cert` | none | A file of the certificates that sign the server's, for `verify-ca` and `verify-full`. |
| `postgres.driver.tcp-keep-alive` | `false` | `true` lets the operating system notice a database that vanished. |
| `rawdata.postgres.publish.lock-timeout-ms` | none | How long a publish waits for the topic's lock before it fails, writing nothing. |
| `rawdata.postgres.consumer.wake-on-publish` | `true` | A publish wakes the same server's readers of the topic, such as the integrity check, at once. |

On a schema that holds rawdata-client 3.1's shared tables, the server does not start until `postgres.migrate-3.1=true`
has moved them. dc 3.0.0 was never released on 3.1, so such a schema comes from an earlier test setup, and dropping it
is simplest (`make stop-postgres-clean`).

`data-collector-server/docker-compose.yml` runs only PostgreSQL (`postgres:18.7-alpine` on port 5432, with the same
init script) and Adminer (port 8080), for a server started from the IDE with a configuration for PostgreSQL.

## Encryption of rawdata content

The rawdata connector can encrypt the content of every message it writes, its manifest too. Each content is encrypted
with AES-256-GCM in its XAES-256-GCM form (a 192-bit random nonce, from which each content gets a key of its own), by
encryption-util 4 through OpenSSL. One key can then encrypt as much as dc will ever write. Each ciphertext names the
key that made it, and is bound to its place: the topic, the position and the content's name. A ciphertext moved to
another place, or changed, does not decrypt, and the read fails. A message removed whole is not detected.

The keys are random 256-bit keys, made by the operator and kept in a secret store, read with the secrets client: the
store is the provider named by `rawdata.encryption.secrets.provider`, configured with its own keys under
`rawdata.encryption.secrets.` (see [Secret stores](#secret-stores)). `rawdata.encryption.keys` names the keys' secrets,
newest first, separated by commas. The first encrypts everything dc writes; every key listed decrypts what names it. A
secret's name is the key's id in each ciphertext (1 to 64 bytes of UTF-8). The keys go from the secrets client's
guarded memory into the store's (safe-buffers), never on the Java heap, and stay there for as long as the store lives;
OpenSSL encrypts with them in place. That memory is configured with `rawdata.encryption.safe.memory.guard` and
`rawdata.encryption.safe.memory.lock`, as the secrets client's is.

A key is 32 bytes as they are, or as 44 characters of Base64 (the standard alphabet, with its padding) for a store
that holds only text, which dc decodes in guarded memory; one final line break after the Base64 is left out. Make a
key once:

```sh
openssl rand 32 > key           # 32 bytes, for a mounted file or a binary secret
openssl rand -base64 32 > key   # 44 characters and a line break, for a store of text
```

To change the key, add a new secret and put its name first: `rawdata.encryption.keys=dc-2027-01,dc-2026-06`. What is
written from then on uses the new key, and what the older keys wrote is still read. **Keep every key for as long as
anything it encrypted is kept**: a key that is lost is data that is lost. A ciphertext that names a key the list does
not have fails the read, naming the key, and no other key is tried.

Encryption fails closed. Without any `rawdata.encryption.*` key, content is not encrypted. Once any of them is set,
the server starts only with encryption: no `rawdata.encryption.secrets.provider`, a provider name that no provider
has, a provider that cannot start, no key named, a name given twice, a secret that is not found, or a key that is not
32 bytes (or Base64 of 32 bytes) stops it. dc's errors name the setting or the key's name, never the key; the error of
a provider that cannot start is the secrets client's, which may name a file or a secret, never a value. Content is
never written in clear instead. The start-up log line `Rawdata encryption enabled: true|false` says whether any
`rawdata.encryption.*` key is set, and the next how many keys there are and which one writes.

A recovery (`/recovery`) copies a topic to another with the same keys: each content is decrypted where it was stored
and encrypted again for the topic it is copied to, with the newest key. A content whose key the list no longer has
stops the recovery there, so keep a key listed for as long as a topic it encrypted may be recovered.

With files that the platform mounts (a Kubernetes or Cloud Run secret volume, a Docker bind mount), from
`examples/profile/filesystem-secrets/conf/application.properties`:

```properties
rawdata.encryption.secrets.provider=mounted
rawdata.encryption.secrets.mounted.directory=/secrets
rawdata.encryption.keys=key
```

The file `/secrets/key` holds the key: 32 bytes, or its Base64.

With Google Secret Manager, on Google Cloud with the metadata server's credentials:

```properties
rawdata.encryption.secrets.provider=google-secret-manager
rawdata.encryption.secrets.project-id=my-project
rawdata.encryption.secrets.credentials=metadata
rawdata.encryption.keys=<name of the secret with the newest key>,<name of an older one>
```

With AWS Secrets Manager, on ECS or EKS with the task's role (a binary secret, or a string of Base64):

```properties
rawdata.encryption.secrets.provider=aws-secrets-manager
rawdata.encryption.secrets.region=eu-north-1
rawdata.encryption.secrets.credentials=container
rawdata.encryption.keys=<name of the secret with the newest key>
```

## Client certificates

Specifications that call services with client certificates (business certificates, Maskinporten) name a certificate
bundle with `certificate` and the `client certificate` of an `oauth` login (see [Specification language](language/auth.md#oauth-logins)). The server loads bundles
in one of two ways, each time a task starts.

### From a directory

Without `data.collector.sslBundle.secrets.provider`, the server scans `data.collector.certs.directory` recursively for files
named `secret.properties`. When the key is not set, the server scans nothing and has no bundles. Each one makes a bundle named after its directory:

```text
/certs
├── ske-test-certs
│   ├── secret.properties
│   ├── testauth-key.pem
│   └── testauth-public.pem
└── ssb-test-certs
    ├── secret.properties
    └── ssb-test.p12
```

`secret.properties` is read with the secrets-client `safe-configuration` provider, in guarded memory: one `key=value`
per line, the value taken as written, with no escapes (it is not the `java.util.Properties` format). File names are
relative to the bundle directory.

| Bundle | Keys |
|---|---|
| PEM | `private.key` (key file), `public.certificate` (certificate file), `secret.passphrase` |
| PKCS#12 | `archive.certificate` (archive file), `secret.passphrase` |
| both, optional | `trust.certificates`: a PEM file of CA certificates, the trust anchors of the servers the bundle is used with when their chain is not in the JDK's `cacerts` |

```properties
secret.passphrase=changeit
private.key=testauth-key.pem
public.certificate=testauth-public.pem
```

When a PEM or PKCS#12 bundle lacks `secret.passphrase` or one of its files (`trust.certificates` included, when it is
set), a `secret.properties` names neither a PEM key and certificate nor an archive, or a second bundle has the same
name, the server logs a warning, skips that bundle and stops scanning. The image declares `/certs` as a volume; set `data.collector.certs.directory=/certs`,
as the example profiles do.

### From a secrets provider

With `data.collector.sslBundle.secrets.provider`, the server reads one bundle from that secret store instead, named
`data.collector.sslBundle.name`, and configures the provider with its own keys under
`data.collector.sslBundle.secrets.` (see [Secret stores](#secret-stores)). A specification uses the bundle by that
name. The keys are in the [reference](#client-certificate-settings). Example with Google Secret Manager on Google
Cloud:

```properties
data.collector.sslBundle.secrets.provider=google-secret-manager
data.collector.sslBundle.secrets.project-id=my-project
data.collector.sslBundle.secrets.credentials=metadata
data.collector.sslBundle.type=p12
data.collector.sslBundle.name=ssb-test-certs
data.collector.sslBundle.archiveCertificate=ssb-test-p12-certificate
data.collector.sslBundle.passphrase=ssb-test-p12-passphrase
```

For a PEM bundle, set `data.collector.sslBundle.type=pem` and name the secrets in
`data.collector.sslBundle.publicCertificate` and `data.collector.sslBundle.privateCertificate` instead of
`archiveCertificate`. With `mounted`, each secret is a file in `data.collector.sslBundle.secrets.mounted.directory`,
PEM files and a PKCS#12 archive as they are.

The bundle's secrets leave the secrets client as `char[]` and `byte[]` copies, because the JDK's `KeyStore` and
`KeyManagerFactory` and BouncyCastle's PEM parser take nothing else, and are wiped once the bundle's `SSLContext` is
built; the private key itself is then on the Java heap, inside the `SSLContext`, as the JDK's TLS needs it.

## Secret stores

The encryption keys (`rawdata.encryption.secrets.*`) and a certificate bundle
(`data.collector.sslBundle.secrets.*`) are read with
[secrets-client](https://github.com/descoped/secrets-client-project) 3.1, which keeps secret values, and the
credentials that reach them, in guarded native memory, never on the Java heap. Each of the two settings names its
provider and gives it its own keys: every key under the prefix is passed to the provider with the prefix's first part
taken off, so `rawdata.encryption.secrets.region` is the provider's `secrets.region`. The image ships these
providers:

| Provider | Store | Keys (after the prefix) | Credentials |
|---|---|---|---|
| `mounted` | files the platform mounts: a Kubernetes or Cloud Run secret volume, the Secrets Store CSI driver, a Docker bind mount; the name of a secret is its path under the directory | `secrets.mounted.directory` | none in the process |
| `google-secret-manager` | Google Secret Manager | `secrets.project-id`, `secrets.credentials` (`application-default` or `metadata`), `secrets.credentials-path`, ... | the metadata server on Google Cloud (pin it with `secrets.credentials=metadata`); for development an `authorized_user` file, as `gcloud auth application-default login` writes it. A service-account key file is refused. |
| `aws-secrets-manager` | AWS Secrets Manager | `secrets.region`, `secrets.credentials` (`container`, `instance`, `profile`, `environment`), ... | the ECS task role or EKS Pod Identity (`container`), EC2 instance metadata (`instance`), a shared credentials file (`profile`). Keys in environment variables are refused unless `secrets.credentials=environment`. |
| `safe-configuration` | a local file of `key=value` lines, for development and tests | `secrets.property-resource-path` | none |

The keys of each provider are in the secrets client's documentation:
[mounted](https://github.com/descoped/secrets-client-project/blob/master/docs/providers/mounted.md),
[google-secret-manager](https://github.com/descoped/secrets-client-project/blob/master/docs/providers/google-secret-manager.md),
[aws-secrets-manager](https://github.com/descoped/secrets-client-project/blob/master/docs/providers/aws-secrets-manager.md),
[safe-configuration](https://github.com/descoped/secrets-client-project/blob/master/docs/providers/safe-configuration.md).
Where the platform mounts secrets as files, `mounted` is the strongest choice: the process holds no credential and
has no network code for its secrets. Never give a secret to the server in an environment variable or a configuration
file of dc: the JVM keeps both as strings on the heap.

What the platform must give the server:

- **Native access.** `java` needs `--enable-native-access=io.descoped.safe`, which `java.args` and
  `check.args` of the image and `build-and-run.sh` give. Without it, a secrets client refuses to start.
- **Linux or macOS**, on x86_64 or aarch64. Elsewhere a secrets client refuses to start.
- **OpenSSL 3** for `google-secret-manager` and `aws-secrets-manager`: `libssl.so.3` and `libcrypto.so.3`, which
  every variant of the image has. Outside the image: the `libssl3` package on Debian and Ubuntu, `brew install
  openssl@3` on macOS. `mounted` and `safe-configuration` do not need it. Google's provider trusts the system's root
  certificates, or only those in `secrets.tls.ca-file`; `javax.net.ssl.trustStore` does not apply.
- **Locked memory.** Secret values are locked in memory (`mlock`), so they are never swapped. A container whose
  locked-memory limit is too small fails with `Cannot lock`. Raise the limit (`docker run --ulimit memlock=8388608`,
  `ulimits: memlock:` in Compose, the `ulimits` of an ECS task definition; Kubernetes takes it from the container
  runtime of the node), or set guarded memory's `safe.memory.lock=preferred` under the prefix of the secrets
  (`rawdata.encryption.safe.memory.lock`, `data.collector.sslBundle.safe.memory.lock`,
  `data.collector.safe.memory.lock`, `data.collector.limits.postgres.safe.memory.lock`), which uses unlocked memory
  when it must, and accepts swap. A
  few pages are enough for dc's secrets. Cloud Run, ECS on Fargate and Docker on EC2 work with their defaults.
- **A seccomp profile**, if the platform filters system calls, that allows the calls of guarded memory (`mmap`,
  `mprotect`, `mlock`, `munlock`, `munmap`, `madvise`, `ftruncate`, `close`, and `syscall` for `memfd_secret` and
  `getrandom`). Docker's default profile allows them.

## The examples

`examples/` holds Compose files, configuration profiles and specifications. See [Examples](../examples/README.md).
The Makefile there passes `WORKDIR`, `PROFILE` and `DC_IMAGE` to `docker compose`; `make` alone lists the targets.

| Profile | Compose file | Content store | Mounts |
|---|---|---|---|
| `filesystem` | `docker-compose-filesystem.yml` | rawdata-client `filesystem` under `examples/target/avro` | `profile/filesystem/conf` on `/conf`, `certs` on `/certs`, `target` on `/target` |
| `filesystem-secrets` | `docker-compose-filesystem-secrets.yml` | as `filesystem`, encrypted, with the key from a mounted file; optionally a certificate bundle from Google Secret Manager | `profile/filesystem-secrets/conf` on `/conf`, `profile/filesystem-secrets/secrets` on `/secrets` (read-only), `profile/filesystem-secrets/certs` on `/certs`, `target` on `/target`; `memlock` raised to 8 MiB |
| `gcs` | `docker-compose-gcs.yml` | rawdata-client `gcs` | `profile/gcs/conf` on `/conf`, `certs` on `/certs`, `target` on `/target` |
| `s3` | `docker-compose-s3.yml` | rawdata-client `s3`; the host's `AWS_ACCESS_KEY_ID`, `AWS_SECRET_ACCESS_KEY` and `AWS_SESSION_TOKEN` are passed on | `profile/s3/conf` on `/conf`, `certs` on `/certs`, `target` on `/target` |
| `postgres` | `docker-compose-postgres.yml` | rawdata-client `postgres`, with PostgreSQL, Adminer, Prometheus and Grafana | `profile/postgres/conf` on `/conf`, `certs` on `/certs` |

Before use:

- `filesystem-secrets`: its start targets create the encryption key with 32 random bytes the first time, as the file
  `profile/filesystem-secrets/secrets/content-key` (readable for the container's user, ignored by git).
  For a certificate bundle from Google Secret Manager, copy
  `profile/filesystem-secrets/conf/application-override.properties.sample` to `application-override.properties` in
  the same directory and fill it in, and copy the file `gcloud auth application-default login` writes to
  `examples/profile/filesystem-secrets/certs/application_default_credentials.json`.
- `gcs`: copy `profile/gcs/conf/application.properties.sample` to `application.properties` in the same directory and
  set `gcs.bucket-name`; put the service-account key at `examples/certs/gcs-secret/gcs_sa_test.json`.
- `s3`: copy `profile/s3/conf/application.properties.sample` to `application.properties` in the same directory and
  set `s3.bucket-name` and `s3.region`; start it from a shell that has AWS credentials in the `AWS_*` variables (for
  example from `aws configure export-credentials --format env`).
- `postgres`, for the MoveIt specification: copy `profile/postgres/conf/application-sample_moveit.properties` to
  `application-override.properties` in the same directory and fill it in.

`application-override.properties`, `certs/` and other secret paths are ignored by git.

The container runs as uid 10001. On Linux, the bind-mounted directories it writes to (such as `examples/target`) must be
writable for that user or for group 0.

Makefile targets, by group (each `-dev` variant uses the local image `data-collector:dev`, the others
`descoped/data-collector:latest`):

| Group | Targets |
|---|---|
| Filesystem | `pull-filesystem`, `start-filesystem`, `start-filesystem-with-console`, `start-filesystem-using-secrets-with-console`, `tail-filesystem`, `stop-filesystem`, `remove-filesystem`, and the `-dev` variants (`start-filesystem-with-console-dev`, `start-filesystem-using-secrets-with-console-dev`, ...) |
| PostgreSQL | `pull-postgres`, `start-postgres`, `start-postgres-with-console`, `tail-postgres`, `stop-postgres`, `stop-postgres-clean` (also removes the volumes, the database volume `dc-postgres-test` included), `remove-postgres`, `open-postgres-adminer`, and the `-dev` variants |
| GCS | `pull-gcs`, `start-gcs`, `tail-gcs`, `stop-gcs`, `stop-gcs-clean`, `remove-gcs`, `open-gcs-adminer`, and the `-dev` variants |
| S3 | `pull-s3`, `start-s3`, `tail-s3`, `stop-s3`, `stop-s3-clean`, `remove-s3`, and the `-dev` variants |
| Dev image | `build-data-collector-dev-image` (Maven build and the debug image), `update-data-collector-dev-image` (the debug image only) |
| Tasks | `collect-enheter-test`, `collect-enheter-download`, `collect-freg-playground`, `collect-freg-konsument-test`, `collect-freg-bulk-uttrekk-prod`, `collect-sirius-person-utkast`, `collect-sirius-person-fastsatt`, `collect-tvinn-test`, `collect-tvinn-api-test`, `collect-altinn-test`, `collect-moveit-test`: each sends `PUT /tasks` with a file from `specs/` |
| Operations | `list-tasks`, `cancel-task` (prints the `curl` command to cancel a task), `health`, `health-all`, `health-alive`, `health-ready` |

The `filesystem` stop targets run `docker compose down -v`.
