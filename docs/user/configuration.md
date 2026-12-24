---
title: "Configuration"
description: "How a key is set, the defaults the image ships, and every key the server reads, grouped by prefix."
order: 12
---

# Configuration

This reference lists every configuration key the dc server reads, grouped by prefix, with its default and its
description. It also describes how to set a key and what happens when a value is invalid. It is for people who run dc.
[Running dc](operations.md) describes how to run the image, and [Security](security.md) what the security-related keys
protect.

## How a key is set

A key has a name, such as `data.collector.server.port`, and a value. The server reads its configuration once, at
startup, and a change takes effect at the next startup. Many keys are read again by each [task](../glossary.md#task),
from the configuration the server started with, so an invalid value of such a key is detected only when a task runs
([When a value is wrong](#when-a-value-is-wrong)).

Every dc key starts with `data.collector.`. The keys of the rawdata client, which writes the topics, keep the client's
own names ([The content store](#the-content-store)). A key that nothing reads is not refused: a misspelt key has no
effect and produces no message.

### The sources and their order

The server collects the keys from these sources, in this order. A later source overrides an earlier one.

1. The built-in defaults, the file `application-defaults.properties` inside the server.
2. A file `application-defaults.properties` in the working directory. In the image this is
   `/opt/dc/application-defaults.properties`, the image's own defaults.
3. The file `/conf/application-defaults.properties`.
4. The file `/conf/application.properties`.
5. The file `/conf/application-override.properties`.
6. The environment variables whose names start with `DC_`.
7. The system properties of the JVM.

A missing file is skipped. `/conf` is a volume of the image, so you mount a host folder there. With three files in
`/conf`, one can contain the settings every deployment shares and another the settings one deployment adds.

The image's specification check and draft commands read the same sources, but only for the plug-in folder. A dry run on
the server reads only the keys for the headers dc adds and `data.collector.secret-headers`.

### Properties files

A properties file has one `key=value` per line, and a line that starts with `#` is a comment. The file is read as
UTF-8, with the rules of Java's properties files: a backslash in a value is written twice, and trailing spaces on a
line are part of the value.

```properties
data.collector.http.contact=mailto:ops@example.com
data.collector.http.accept-language=en-GB, en;q=0.9
```

### Environment variables

The variable's name is `DC_` followed by the key exactly as written, with its dots, dashes and case:
`DC_data.collector.server.port` sets `data.collector.server.port`. A variable in upper case with `_` for the dots is a
different key: `DC_HTTP_PORT` sets the key `HTTP_PORT`, which nothing reads.

In this run the server received `DC_HTTP_PORT=8080` and kept listening on 9990. The file `token.env` contains the three
variables of the server's token ([The server's token](security.md#the-servers-token)):

```console
$ docker run -d --name dc-config -p 127.0.0.1:9990:9990 \
    -v "$PWD/secrets:/dc-secrets:ro" --env-file token.env \
    -e DC_HTTP_PORT=8080 -e DC_data.collector.task.limit=100 \
    data-collector:dev
$ docker logs dc-config 2>&1 | grep -o 'Listening on .*'
Listening on 0.0.0.0:9990
```

Docker and Compose pass a variable with dots in its name unchanged. Some shells cannot `export` such a name;
`env 'DC_data.collector.server.port=9991' java ...` sets it for one command. A variable that is set and empty sets the
key to an empty value, which most keys treat as not set.

### System properties

A system property has the key's name, with no prefix, and overrides variables and files. In the image, you pass a system
property in the variable `JAVA_TOOL_OPTIONS`. In this run the variable set a valid contact, the system property set an
invalid one, and the system property won:

```console
$ docker run --rm --name dc-config -v "$PWD/secrets:/dc-secrets:ro" \
    --env-file token.env \
    -e DC_data.collector.http.contact=mailto:ops@example.com \
    -e JAVA_TOOL_OPTIONS=-Ddata.collector.http.contact=ops@example.com \
    data-collector:dev
Picked up JAVA_TOOL_OPTIONS: -Ddata.collector.http.contact=ops@example.com
...
Caused by: java.lang.IllegalArgumentException: data.collector.http.contact is not an http or https URL or a mailto: address, without spaces, parentheses or a backslash
```

The server exited with code 1.

### Values are literal

A value is literal. `${name}` in a value is not replaced by another key's value, and nothing in a value is evaluated. A
key cannot be defined in terms of another.

### The form of a key

Every dc key has the same form. dc's build checks the first two rules for every key the server and its plug-ins read:

- It starts with `data.collector.`, and its parts between the dots are lower case words joined by `-`:
  `data.collector.limits.blocks-per-run`, never `blocksPerRun` or `blocks_per_run`.
- A duration key names no unit of time: `data.collector.http.request-timeout`, not `request-timeout-seconds`. Its
  value is an ISO-8601 duration, which states its unit itself.
- A key for a size in bytes has `bytes` in its name (`data.collector.http.max-body-bytes`), and its value is a number
  of bytes.
- A key that names a folder ends with `directory` (`data.collector.plugins.directory`), the word the secret stores also
  use.
- A key is named after its content: `data.collector.lmdb.directory` is the folder of the server's LMDB databases.

The keys that dc passes on to a library keep the library's names under dc's prefix: those under
`data.collector.secrets.` and `data.collector.safe.`, and each `secrets.` and `safe.` under another prefix. A key under
`data.collector.settings.`, `data.collector.credentials.` or `data.collector.connector.` contains a name that a
specification or a connector provides.

### The form of a value

- **A duration** is an ISO-8601 duration: `PT30S` is 30 seconds, `PT0.5S` half a second, `P7D` seven days. A value
  that is not one, or is below zero, is refused with the key's name.
- **A boolean** is `true` or `false`, and the keys that validate it refuse any other value. A few keys, named in their
  rows, treat `true` in any case as `true` and any other value as `false`.
- **A number** is a whole number. A size in bytes is written in bytes: `268435456` is 256 MiB.
- **A list** is separated by commas, or by commas or spaces where the key's row says so. The spaces around an entry are
  trimmed, except in the CORS keys.
- **An empty value** is treated as not set by most keys, which then use their default.

### See which keys the server has

`GET /health?config` lists every key the server received, from every source, each value shown as `****`. A key that
nothing reads is listed too, so you can find a misspelt key there. In the run above, with `DC_HTTP_PORT=8080`:

```console
$ curl -s -H "Authorization: Bearer $(cat secrets/bearer-token)" \
    'http://127.0.0.1:9990/health?config' \
    | jq '.configuration | {"data.collector.server.port",
          "data.collector.task.limit", HTTP_PORT, HOME}'
{
  "data.collector.server.port": "****",
  "data.collector.task.limit": "****",
  "HTTP_PORT": "****",
  "HOME": "****"
}
```

The image sets the variable `DC_HOME=/opt/dc` for itself, so the list also has the key `HOME`, which nothing reads.
The JVM's system properties are among the keys too.

## The defaults the image ships

The server's built-in `application-defaults.properties` contains the defaults of the image and of a server started from
the build:

```properties
data.collector.server.host=0.0.0.0
data.collector.server.port=9990
data.collector.content.store=rawdata
rawdata.client.provider=memory
rawdata.postgres.consumer.prefetch-size=100
rawdata.postgres.consumer.prefetch-poll-interval-when-empty=1000
```

With only these, the topics are kept in memory and are lost when the server stops. The image adds
`/opt/dc/application-defaults.properties`, which overrides the built-in defaults and is overridden by every other
source:

```properties
data.collector.plugins.directory=/opt/dc/plugins
data.collector.lmdb.directory=/var/lib/dc/lmdb
data.collector.dump.directory=/var/lib/dc/storage
data.collector.specifications.directory=/var/lib/dc/specifications
```

A server started from the build, outside the image, has no such file: it loads no plug-ins and keeps its databases in
`lmdb` under its working directory. The image's log configurations and the `java` arguments are files, not keys
([Folders in the image](operations.md#folders-in-the-image)). The repository's stack sets its keys as `DC_` variables in
its compose files ([The stack](operations.md#the-stack)).

## The keys

The keys follow, grouped by purpose. Each table's heading is the prefix its keys share, and the table lists each key
without that prefix. "Default" is the value a key has when it is not set, and for most keys also when it is empty.
"None" means the key has no value and the feature it enables is off.

## The server

The server's own keys: its listen address, its token, CORS, and logging.

### Address and port (`data.collector.server.*`)

These keys are read when the server starts.

| Key | Default | Meaning | Example |
|---|---|---|---|
| `host` | `0.0.0.0` | The server's listen address. | `127.0.0.1` |
| `port` | `9990` | The server's listen port. In the image, keep 9990 or publish the port you set. | `8080` |
| `max-body-bytes` | `16777216` (16 MiB) | The maximum request body size of a task, a check, a dry run, a formatting, a draft or a stored specification. A larger one is rejected with `413`. | `1048576` |

### Stored specifications and topic content (`data.collector.*`)

These keys configure what the [REST API](rest-api.md#stored-specifications) stores and reads. They are read when the
server starts.

| Key | Default | Meaning | Example |
|---|---|---|---|
| `specifications.directory` | none; `/var/lib/dc/specifications` in the image | The folder of the stored specifications, one `<name>.dc` file each. It is created at the first write. Without it, the stored-specification endpoints return `404`. | `/specifications` |
| `content.browse.encrypted` | `false` | `true` lets `/topics` return the content of an encrypted content store as plain text, and lets `POST /specifications/probe` return a source's response on a server with one. Any value but `true`, in any case, is `false`. | `true` |

In a container, mount the folder so that the specifications persist when the container is recreated, and let the
server's user (uid 10001, or group 0) write to it. When more than one dc instance shares one folder, `If-Match` protects
a specification against the writers of one instance only.

### The server's token (`data.collector.server.authentication.*`)

Every endpoint requires the server's token, and the server does not start without it.
[The server's token](security.md#the-servers-token) describes how to generate it and where to keep it.

| Key | Default | Meaning | Example |
|---|---|---|---|
| `provider` | `bearer` | The authenticator. The server has one, `bearer`. | `bearer` |
| `bearer.secret` | none | The name of the secret that contains the token, at least 32 bytes. | `bearer-token` |
| `secrets.provider` | none | The [secret store](security.md#secret-stores) the token is read from. | `mounted` |
| `secrets.*` | none | The secret store's own keys, passed to it with this prefix's `data.collector.server.authentication.` removed. | `secrets.mounted.directory=/dc-secrets` |
| `safe.*` | none | The [guarded memory](security.md#secrets-in-guarded-memory) the token is read into. | `safe.memory.lock=preferred` |

### CORS (`data.collector.server.cors.allow.*`)

CORS is off until `data.collector.server.cors.allow.origin` is set. [CORS and JMX](security.md#cors-and-jmx) describes
what it allows.

| Key | Default | Meaning | Example |
|---|---|---|---|
| `origin` | none | Regular expressions, separated by commas without spaces. An `Origin` that one matches in full gets the CORS headers. | `https://app\.example\.com` |
| `methods` | `POST,GET,PUT,DELETE,HEAD` | The methods a browser may request, separated by commas without spaces. | `GET,PUT` |
| `headers` | `Content-Type,Authorization` | The request headers a browser may request, separated by commas without spaces. | `Content-Type,Authorization,X-Request-Id` |
| `credentials` | `false` | `true` adds `Access-Control-Allow-Credentials: true`. Any value but `true`, in any case, is `false`. | `true` |
| `max-age` | `PT15M` | How long a browser may cache a preflight response, sent in whole seconds. | `PT1M` |

In a properties file a backslash in `data.collector.server.cors.allow.origin` is written twice:
`https://app\\.example\\.com`.

### Logging and metrics (`data.collector.*`)

| Key | Default | Meaning | Example |
|---|---|---|---|
| `print-specification` | `false` | `true` logs the model of each specification a task runs. Any value but `true`, in any case, is `false`. | `true` |
| `metrics.jvm.disabled` | `false` | `true` excludes the JVM and process metrics from `/metrics`. Any value but `true`, in any case, is `false`. | `true` |

## Plug-ins

At startup the server loads third-party plug-ins from one folder.

### The plug-ins' folder (`data.collector.plugins.*`)

| Key | Default | Meaning | Example |
|---|---|---|---|
| `directory` | `/opt/dc/plugins` in the image; none outside it | The folder of third-party plug-ins, one folder each. Without the key, or without the folder, none is loaded. | `/opt/dc/plugins` |

A jar directly in the folder, or a plug-in that cannot be loaded, stops the startup. The plug-ins the image ships need
no key ([Adding plug-ins](operations.md#adding-plug-ins)). The specification check and the draft command read this key
too. A plug-in may read its own keys, which its documentation names.

## The content store

The content store writes the topics. These keys select it, configure the rawdata client it writes through, and enable
encryption.

### The store (`data.collector.content.*`)

| Key | Default | Meaning | Example |
|---|---|---|---|
| `store` | `rawdata` | The [content store](../glossary.md#content-store) the topics are written to: `rawdata`, `discarding`, or one a plug-in adds. An unknown name stops the startup. | `discarding` |

### The rawdata client (`rawdata.*`)

The store `rawdata` writes through the rawdata client, whose keys keep the client's names.

| Key | Default | Meaning | Example |
|---|---|---|---|
| `client.provider` | `memory` | Where the client keeps the topics: `memory`, `discard`, `filesystem`, `postgres`, `gcs` or `s3`. | `filesystem` |
| `limits.max-position-bytes` | `2000` | The maximum [position](../glossary.md#position) length, in UTF-8 bytes. | `4000` |
| `limits.max-publish-bytes` | `268435456` (256 MiB) | The maximum number of bytes in one write, at most 512 MiB. It fits the longest position and 32 bytes more. | `134217728` |

### Reading from PostgreSQL (`rawdata.postgres.consumer.*`)

The rawdata client's provider `postgres` reads a topic with these keys.

| Key | Default | Meaning | Example |
|---|---|---|---|
| `prefetch-size` | `100` | The number of messages it fetches per batch. | `500` |
| `prefetch-poll-interval-when-empty` | `1000` | The poll interval, in milliseconds, for a topic that has nothing new. | `500` |

### The providers' own keys

Each provider of the rawdata client has its own keys, and the server passes it every key it has. The compose setups of
the stack use these:

| Provider | Keys in the compose setups |
|---|---|
| `filesystem` | `filesystem.storage-folder` (the topics), `local-temp-folder` (writes before upload), `avro-file.max.seconds`, `avro-file.max.bytes`, `avro-file.sync.interval`, `listing.min-interval-seconds` |
| `postgres` | `postgres.driver.host`, `.port`, `.user`, `.password`, `.database` |
| `gcs` | `gcs.bucket-name`, `gcs.service-account.key-file`, `gcs.listing.min-interval-seconds`, `local-temp-folder`, the `avro-file.*` keys |
| `s3` | `s3.bucket-name`, `s3.region`, `s3.prefix`, `s3.listing.min-interval-seconds`, `local-temp-folder`, the `avro-file.*` keys |

`local-temp-folder` must outlive the process, so it is a folder on a volume. A recovery writes through a second store
with the same keys, which gets `local-temp-folder` with the suffix `-recovery`.

### Encryption of content (`data.collector.content.rawdata.encryption.*`)

The topics are encrypted when any key under this prefix is set, and then the server starts only with encryption.
[Encryption of content](security.md#encryption-of-content) describes how to generate the keys and rotate them.

| Key | Default | Meaning | Example |
|---|---|---|---|
| `keys` | none | The names of the secrets that contain the content keys, newest first, separated by commas. | `content-key` |
| `secrets.provider` | none | The secret store the content keys are read from. | `mounted` |
| `secrets.*` | none | The store's own keys, with `data.collector.content.rawdata.encryption.` removed. | `secrets.mounted.directory=/secrets` |
| `safe.*` | none | The guarded memory of the content keys. | `safe.memory.lock=preferred` |

A [journey](../glossary.md#journey) that gives a login its session, or types a secret, runs only when
`data.collector.content.rawdata.encryption.keys` is set.

## Tasks

You set a task's settings (`limit`, `read-ahead`, `debug`, `previous`) on `PUT /tasks`
([Task settings](rest-api.md#task-settings)). These keys are the defaults of the first three, validated when the server
starts. `previous` has no default.

### Task defaults (`data.collector.task.*`)

| Key | Default | Meaning | Example |
|---|---|---|---|
| `limit` | none: no limit | The task's [entry limit](../glossary.md#entry-limit), a whole number from 1. | `1000` |
| `read-ahead` | `0` | The number of unreleased positions a feed may buffer before it requests its next page, from 0. | `5` |
| `debug` | `false` | `true` makes each task log every response it fetches, including its body, with secret values masked. | `true` |

### Workers (`data.collector.worker.*`)

| Key | Default | Meaning | Example |
|---|---|---|---|
| `threads` | the processors and 2 | The maximum number of items, entries or pieces of work a task processes concurrently. `-1` also means the default. | `20` |
| `item-batch` | `0` | The items of a response are started in batches of this size. `0` starts them without batches. | `100` |
| `stop-timeout` | `PT30S` | How long a stopping server waits for its tasks, then its checks, then its recoveries. | `PT1M` |

A value of `threads` under 1, other than `-1`, or one that is not a number makes `PUT /tasks` return `500`.

## Values a specification reads

A specification reads a value of the configuration with `setting '<name>'`
([Values](../language/core.md#values) in the core of the language).

### Settings (`data.collector.settings.*`)

| Key | Default | Meaning | Example |
|---|---|---|---|
| `<name>` | none | The value of `setting '<name>'` in a specification. A step that needs an unset setting fails. | `acme.client-id=acme-orders` |

A setting is secret wherever it is used, so its value is masked in logs and responses. A password or a token is never a
setting: it is a `secret '<name>'`, read from a secret store ([Credentials and secrets](#credentials-and-secrets)).

## The HTTP client

These keys are read by each task, when it is created or when it starts. A header line of a source, a login or a request
replaces the `User-Agent` and the `Accept-Language` dc adds
([The headers dc adds](../language/api.md#the-headers-dc-adds)).

### Timeouts and retries (`data.collector.http.*`)

| Key | Default | Meaning | Example |
|---|---|---|---|
| `connect-timeout` | `PT20S` | The connection timeout. Above zero. | `PT10S` |
| `request-timeout` | `PT15S` | The timeout for an attempt's response. A journey's step deadlines are also derived from it. | `PT1M` |
| `attempts` | `3` | The number of attempts per request. | `5` |
| `retry-wait` | `PT0.15S` | The delay after a failed attempt. | `PT0.5S` |
| `retry-after.max` | `PT5M` | The maximum `Retry-After` dc waits for; a longer one fails the request, except at a host with a budget. | `PT1M` |
| `backoff.first` | `PT1S` | The maximum delay after a request's first busy response without `Retry-After`, doubled after each, with full jitter. | `PT2S` |
| `backoff.max` | `PT1M` | The maximum delay after a busy response without `Retry-After`. Not shorter than `backoff.first`. | `PT5M` |

A busy response is a `429`, a `503` or a status of `busy when status`. At a host with a budget, a longer `Retry-After`
holds the budget until that time, and the next attempt waits for units within `data.collector.limits.budget-wait`. A
host is paused for at most `data.collector.http.retry-after.max`.

### Bodies and headers (`data.collector.http.*`)

| Key | Default | Meaning | Example |
|---|---|---|---|
| `version` | `HTTP_2` | The HTTP version dc requests: `HTTP_2` or `HTTP_1_1`, in any case. | `HTTP_1_1` |
| `max-body-bytes` | `268435456` (256 MiB) | The maximum decoded size of a body dc buffers whole, from 1 to `2147483639`. A larger one fails with `response.too-large`. | `67108864` |
| `max-stream-bytes` | `8589934592` (8 GiB) | The maximum decoded size of a body an item stream is read from, in its file. | `1073741824` |
| `user-agent` | none | A `User-Agent` that replaces dc's whole value. | `acme-collector/1.0` |
| `contact` | none | An `http`, `https` or `mailto:` URL, added to dc's `User-Agent` as `(+<contact>)`. Validated at startup. | `mailto:ops@example.com` |
| `accept-language` | none: no header | The `Accept-Language` dc sends, a list of language ranges. Validated at startup. | `en-GB, en;q=0.9` |
| `host-mapping` | none | `origin=baseURL` pairs, separated by `;`, that redirect an origin's requests to another base URL. | `https://api.example.com=http://acme` |

`data.collector.secret-headers` names additional headers whose values are masked in logs and manifests, separated by
commas (default none; example `X-Acme-Ident`). Some headers are masked without it
([Redaction in logs and responses](security.md#redaction-in-logs-and-responses)).

`host-mapping` is for tests and for the documentation's stand-in: the setup `acme` sends `https://api.example.com` to
the stand-in this way ([The Acme stand-in](../../examples/compose/acme/README.md)). The manifest and a failure keep the
URL the specification requested, and the server logs a warning when the key is set.

## Redirects and the address guard

dc follows each redirect itself and checks every hop with the [address guard](../glossary.md#address-guard).
[The address guard](security.md#the-address-guard) describes what it refuses and why.

### Redirects and addresses (`data.collector.http.*`)

| Key | Default | Meaning | Example |
|---|---|---|---|
| `redirects.max` | `10` | The maximum number of redirects per request. `0` follows none, and the redirect is the response. | `5` |
| `allowed-addresses` | none | Private blocks, addresses and host names dc may connect to for a host the specification does not write, separated by commas or spaces. | `10.20.0.0/16, intranet.example.com` |

## Limits per host

Every request acquires a permit at its host's gate in the [host limiter](../glossary.md#host-limiter). The
specification declares the caps for its hosts, and these keys are the operator's.
[Limits per host](limits.md) describes how the limiter works.

### Blocks and budgets (`data.collector.limits.*`)

| Key | Default | Meaning | Example |
|---|---|---|---|
| `block-cool-down` | `PT15M` | How long a [block](../glossary.md#block) fails the requests to its host. | `PT1H` |
| `wait-for-block` | `false` | `true` makes an attempt to a blocked host wait until the cool-down ends. A run's last block still fails it. | `true` |
| `blocks-per-run` | `2` | The number of blocks of a host that a run meets before its work on that host ends, from 1. | `1` |
| `budget-wait` | `PT1H` | The maximum time a request waits for units of a [budget](../language/api.md#budgets-and-costs); a longer wait ends the run's work on the host. | `PT6H` |
| `forget` | `P7D` | How long after a host's last block the ceiling that the block lowered rises again. Above zero. | `P1D` |
| `idle` | `PT10M` | How long a host that no run uses keeps its gate before it is evicted from memory. | `PT30M` |

### Hosts for clients outside dc (`data.collector.limits.admission.<name>.*`)

The hosts that [clients outside dc](limits.md#limits-for-clients-outside-dc) can be admitted to. `<name>` is a name of
your choice, one per host. An unknown key, a missing origin or an invalid limit stops the server's start.

| Key | Default | Meaning | Example |
|---|---|---|---|
| `origin` | none | Required. The host's origin: scheme, host and optional port. | `https://llm.example.com` |
| `limits` | none | The lines of a [`limits` block](../language/api.md#limits), separated by line breaks (`\n` in a properties file). | `at most 2 at once` |

### The host state store (`data.collector.limits.*`)

The [host state store](../glossary.md#host-state-store) persists the limiter's learned state and the active blocks
across restarts. These keys are read when the server starts.

| Key | Default | Meaning | Example |
|---|---|---|---|
| `store` | `local` | `local`, in the server's LMDB, or a store a plug-in provides, such as `postgres`. | `postgres` |
| `hosts-kept` | `10000` | The maximum number of hosts the store keeps; the least recently written is dropped first. | `50000` |
| `egress` | none | The name of the network this server sends from: up to 100 letters, digits, `.`, `_`, `:`, `/` or `-`. | `nat-gw-1` |
| `lease` | `PT10S` | The interval at which a server renews its leases on a shared store, from `PT0.001S` to `PT1H`. | `PT5S` |

A host whose budget instances currently share is never dropped for `hosts-kept`. Servers that share a store and an
egress share each host's budget, and need synchronized clocks
([Several instances](operations.md#several-instances-postgres)).

### The store `postgres` (`data.collector.limits.postgres.*`)

The store `postgres` is a plug-in that the image ships, used only when `data.collector.limits.store` names it. A
missing required key, or a value it refuses, stops the startup.

| Key | Default | Meaning | Example |
|---|---|---|---|
| `host` | none (required) | The database server's host name or address. | `db.example.com` |
| `port` | `5432` | Its port. | `5433` |
| `database` | none (required) | The database. | `dc` |
| `user` | none (required) | The user. | `dc` |
| `schema` | the user's search path | The schema of the tables, in lower case. | `dc_limits` |
| `ssl-mode` | `verify-full` | `verify-full` (certificate chain and host name), `verify-ca` or `disable`. | `verify-ca` |
| `ssl-root-cert` | the JVM's trust store | The file of the CA certificates that sign the database server's certificate. | `/certs/db-ca.pem` |
| `timeout` | `PT5S` | The timeout of a connection, and of a statement on it. Above zero. | `PT10S` |
| `password` | none: no password | The name of the secret that contains the password. It needs `secrets.provider`. | `limits-db-password` |
| `secrets.provider` | none | The secret store the password is read from. | `mounted` |
| `secrets.*` | none | The store's own keys, with `data.collector.limits.postgres.` removed. | `secrets.mounted.directory=/secrets` |
| `safe.*` | none | The guarded memory of the password. | `safe.memory.lock=preferred` |

It also reads `data.collector.limits.hosts-kept` and `data.collector.limits.lease`.

## Crawls

These keys are read by each [crawl](../glossary.md#crawl) when it starts. [Crawling a site](crawling.md) describes how
they work in a crawl.

### Crawl limits (`data.collector.crawl.*`)

| Key | Default | Meaning | Example |
|---|---|---|---|
| `max-pages` | `10000` | The maximum number of entries of a crawl whose specification declares none, and the maximum a specification may declare. | `50000` |
| `max-crawl-delay` | `PT30S` | The maximum `crawl-delay` of a `robots.txt` that a crawl honors; a longer one fails the run. | `PT1M` |
| `failures-in-a-row` | `10` | The number of consecutive entries, in the frontier's order, that failed with no response, a 5xx or a 429, at which the run fails. | `25` |
| `robots-override-hosts` | none | The hosts on which a crawl's `robots allow` may apply, exact or `*.example.com`, separated by commas. | `www.example.com` |

[The robots.txt override for your own site](crawling.md#the-robotstxt-override-for-your-own-site) describes what
`robots-override-hosts` overrides.

### Hosts with no limits (`data.collector.limits.crawl-default.*`)

| Key | Default | Meaning | Example |
|---|---|---|---|
| `at-once` | `2` | The maximum concurrency of attempts to a host of a crawl's scope that the specification declares no limits for. | `4` |
| `spacing` | `PT0.5S` | The minimum interval between two request starts to such a host. | `PT1S` |

## Connectors

These keys are read by each run of a [connector](../glossary.md#connector) when it starts.
[What a walk stores](connectors.md#what-a-walk-stores) and [Checkpoints](connectors.md#checkpoints) describe how they
are used.

### Checkpoints (`data.collector.walk.*`)

| Key | Default | Meaning | Example |
|---|---|---|---|
| `checkpoint-records` | `256` | The number of a walk's commit records after which its whole state is written to the page topic, from 1. | `1000` |
| `checkpoint-bytes` | `1048576` (1 MiB) | The maximum size of one record of a checkpoint; a larger state takes more records. From 1. | `4194304` |

A checkpoint is also written when the commits since the last checkpoint wrote as much as the whole state, and at the end
of each pass.

### A connector's own keys (`data.collector.connector.*`)

| Key | Default | Meaning | Example |
|---|---|---|---|
| `<name>.<key>` | none | A connector-specific key of the connector `<name>`. It requests only `<key>` and is given no other key. | `acme.page-size=50` |

A connector's documentation names its keys.

## The browser fetcher and Chromium

The fetcher `browser` reads these keys when a run first uses it, and at least one endpoint list is set.
[The browsers](operations.md#the-browsers) describes how to run Lightpanda and Chromium beside dc.

### Browsers (`data.collector.browser.*`)

| Key | Default | Meaning | Example |
|---|---|---|---|
| `endpoints` | none | The DevTools endpoints of the Lightpanda browsers, `ws` or `wss` URLs, separated by commas or spaces. | `ws://browser-1:9222/` |
| `slots-per-endpoint` | `5` | The number of pages each Lightpanda renders concurrently, from 1. Lightpanda's `--cdp-max-connections` is the same. | `3` |
| `page-requests` | `100` | The maximum number of requests a page may make besides its document. `0` allows none. | `50` |
| `chromium.endpoints` | none | The DevTools servers of the journeys' Chromium browsers, `http` URLs with a host and a port. | `http://chromium:9222` |
| `chromium.egress-proxy` | none: no session opens | The `http` URL of the [egress proxy](security.md#a-journeys-network) a session's traffic goes through. | `http://egress:3128` |

Each Chromium endpoint serves one session at a time.

### Journeys (`data.collector.journey.*`)

| Key | Default | Meaning | Example |
|---|---|---|---|
| `allowed-origins` | none: every journey in a browser is refused | The origins a journey's browser may open, separated by commas. | `https://login.example.com,https://www.example.com` |

A journey by requests does not read it. [A journey's network](security.md#a-journeys-network) explains why.

## Credentials and secrets

A specification's `secret '<name>'` and a login's credentials are read from the secret store these keys name, and are
sent only where the operator binds them. [Security](security.md) states the rules, and [Logins](logins.md) shows them in
use.

### The specifications' secret store (`data.collector.*`)

| Key | Default | Meaning | Example |
|---|---|---|---|
| `secrets.provider` | none: a run that reads a secret fails | The [secret store](security.md#secret-stores) of the runs' secrets. | `mounted` |
| `secrets.*` | none | The store's own keys, passed to it with `data.collector.` removed. | `secrets.mounted.directory=/secrets` |
| `safe.*` | none | The guarded memory of the runs' secrets. | `safe.memory.lock=preferred` |

### Bindings (`data.collector.credentials.*`)

| Key | Default | Meaning | Example |
|---|---|---|---|
| `<name>.origins` | none: the secret is refused | The origins a `secret '<name>'` may be sent to, or a signer's key `<name>` may sign for, separated by commas or spaces. | `https://api.example.com` |
| `<name>.issuers` | none: the credential goes to no issuer | The issuers an `oauth` login's credential `<name>` may be sent to, separated by commas or spaces. | `https://login.example.com` |

`<name>` is the name the specification declares, and may contain dots. A run that names a secret with no binding is
refused before it sends anything ([Secrets in a specification](security.md#secrets-in-a-specification),
[A login's credentials](security.md#a-logins-credentials-and-their-issuers)).

## Client certificates

A specification that names a certificate bundle gets it from a folder or from a secret store. A specification that
names one when neither is configured is refused. [Client certificates](security.md#client-certificates) describes the
layout of each.

### A folder of bundles (`data.collector.certs.*`)

| Key | Default | Meaning | Example |
|---|---|---|---|
| `directory` | none | A folder whose subfolders are bundles, each with its `secret.properties`. Read when no secret store is set. | `/certs` |

### A bundle in a secret store (`data.collector.ssl-bundle.*`)

| Key | Default | Meaning | Example |
|---|---|---|---|
| `secrets.provider` | none | The secret store that contains one bundle. When it is set, the folder is not read. | `google-secret-manager` |
| `secrets.*` | none | The store's own keys, with `data.collector.ssl-bundle.` removed. | `secrets.project-id=acme-project` |
| `safe.*` | none | The guarded memory of the bundle. | `safe.memory.lock=preferred` |
| `name` | none | The bundle's name, as the specification names it. | `acme-client` |
| `public-certificate` | none | The name of the secret that contains the certificate, in PEM. | `acme-client-certificate` |
| `private-certificate` | none | The name of the secret that contains its private key, in PEM. | `acme-client-key` |
| `passphrase` | none | The name of the secret that contains the passphrase of an encrypted key. | `acme-client-passphrase` |
| `trust-certificates` | none: the JVM's trust store | The name of the secret that contains the servers' CA certificates in PEM. Once set, it must exist. | `acme-client-ca` |

## The server's databases, the integrity check, recovery and the dump

[Integrity check and recovery](operations.md#integrity-check-and-recovery) and
[A topic as files](operations.md#a-topic-as-files) describe how these are used.

### LMDB databases (`data.collector.lmdb.*`)

| Key | Default | Meaning | Example |
|---|---|---|---|
| `directory` | `/var/lib/dc/lmdb` in the image; `lmdb` outside it | The folder of the topics' indexes and the local host state store. A path that starts with `.` gets `lmdb` appended. | `/data/lmdb` |
| `max-bytes` | `52428800` (50 MiB) | The maximum size each of those databases may grow to, at least 1 MiB. | `209715200` |

### The integrity check (`data.collector.integrity-check.*`)

| Key | Default | Meaning | Example |
|---|---|---|---|
| `timeout` | `PT15S` | How long the check waits for a topic's next message before it ends. | `PT1M` |

### A topic as files (`data.collector.dump.*`)

| Key | Default | Meaning | Example |
|---|---|---|---|
| `enabled` | `false` | `true` writes the messages of one topic to files as they are stored. Any value but `true`, in any case, is `false`. | `true` |
| `topic` | none | The topic to write. Without a valid topic name nothing is written, and a warning is logged. | `acme-orders` |
| `directory` | `/var/lib/dc/storage` in the image; none outside it | The output folder. Empty is `storage` in the working directory; not set, nothing is written. | `/rawdata/dump` |

## When a value is wrong

An invalid value is detected at one of three points: at server startup, at task creation, or at task start. The error
message names the key and what it accepts, and does not show the value, except for the keys this section names.

### At the start

The server validates these keys when it starts, and does not start with an invalid one: the server's token and its
secret store, `data.collector.server.port` and `.max-body-bytes`, `data.collector.worker.stop-timeout`,
`data.collector.integrity-check.timeout`, the three task defaults, `data.collector.http.contact` and
`.accept-language`, the plug-in folder, the content store and its encryption, the CORS keys when CORS is on, and the
host state store. The store's keys are `data.collector.limits.forget`, `.egress`, `.lease` and `.hosts-kept`, with
`data.collector.lmdb.max-bytes` for `local` or the keys of `postgres`. The JVM exits with code 1, and the error message
is the last `Caused by` in the log:

```console
$ docker run --rm --name dc-config -v "$PWD/secrets:/dc-secrets:ro" \
    --env-file token.env -e DC_data.collector.task.limit=abc \
    data-collector:dev
...
Caused by: java.lang.IllegalArgumentException: The configuration key data.collector.task.limit takes a whole number from 1
```

A file in `/conf` is validated the same way. With `data.collector.http.contact=ops@example.com`, which has no `mailto:`,
in `/conf/application.properties`:

```text
Caused by: java.lang.IllegalArgumentException: data.collector.http.contact is not an http or https URL or a mailto: address, without spaces, parentheses or a backslash
```

A host state store the server does not have also stops the startup:

```console
$ docker run --rm --name dc-config -v "$PWD/secrets:/dc-secrets:ro" \
    --env-file token.env -e DC_data.collector.limits.store=redis \
    data-collector:dev
...
Exception in thread "main" java.lang.IllegalArgumentException: data.collector.limits.store names no host state store this server has; it has local and postgres
```

Not finished: for two keys validated at startup, the error shows the invalid value and does not name the key. A value of
`data.collector.server.port` that is not a whole number fails with `NumberFormatException: For input string: "..."`.
A regular expression in `data.collector.server.cors.allow.origin` that does not compile fails with a
`PatternSyntaxException`, whose message quotes the expression.

### When a task is created

These keys are read when `PUT /tasks` creates a task: `data.collector.http.allowed-addresses`,
`data.collector.credentials.<name>.origins`, `data.collector.http.version`, `.host-mapping` and `.connect-timeout`,
`data.collector.worker.threads`, and the client certificates. An invalid value makes `PUT /tasks` return `500` with no
body, and the log names the key.

These runs used the stack with the setup `acme` ([Getting started](getting-started.md#start-dc-and-the-acme-api)),
each key in `data-collector-server/local/conf/application.properties` and the server restarted with `just restart`.
With `data.collector.http.allowed-addresses=10.0.0.0/33`:

```console
$ curl -s -X PUT "$DC/tasks?limit=5" -H "Authorization: Bearer $DC_TOKEN" \
    --data-binary @examples/compose/acme/acme-orders.dc -w '\n%{http_code}\n'

500
```

The server's log, each line without its time and thread:

```text
ERROR request - UT005071: Undertow request failed HttpServerExchange{ PUT /tasks}

java.lang.IllegalArgumentException: data.collector.http.allowed-addresses: entry 1 is not a CIDR, an address or a host name
```

### When a task starts

A task's other keys are read when its run starts: the HTTP client's delays, attempts and body limits, the headers dc
adds, the redirects, the limiter's keys, the crawl's and the walk's keys, a journey's origins and the browser's keys.
`PUT /tasks` returns `201`, the task fails immediately, and the log gives the cause. With
`data.collector.http.redirects.max=-1`, the same request returned `201`, and the log reported, without the time and the
thread:

```text
ERROR WorkerService - Completed worker: [FAILED] 01a26f6c-7ea1-730f-8ab7-e2f8be29a5b1
ERROR WorkManager - Worker failed: java.util.concurrent.CompletionException: java.lang.IllegalArgumentException: data.collector.http.redirects.max is under 0
```

Not finished: an invalid value of a key that is read when a task is created or starts does not stop the server's
startup, so only the first task detects it. Check a new configuration with a short task, such as one with `limit=1`.

Not finished: for a few keys, the log shows the invalid value and does not name the key. A value of
`data.collector.http.attempts`, `data.collector.http.redirects.max`, `data.collector.worker.threads`,
`data.collector.worker.item-batch` or `data.collector.limits.blocks-per-run` that is not a whole number fails with
`NumberFormatException`, and so does a value that is set and empty. A value of `data.collector.http.version` that is not
a version fails with `No enum constant ...` and the value. An invalid `rawdata.limits.max-position-bytes` or
`rawdata.limits.max-publish-bytes` is shown in the message that names it. With `data.collector.http.attempts=three`:

```text
ERROR WorkManager - Worker failed: java.util.concurrent.CompletionException: java.lang.NumberFormatException: For input string: "three"
```

### A misspelt key

The server accepts every key it is given and reads only those it knows. A misspelt key, or a variable written in upper
case, produces no message and leaves the default in effect.
[See which keys the server has](#see-which-keys-the-server-has) shows how to find it.
