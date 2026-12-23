---
title: "Configuration"
description: "How a key is set, the defaults the image ships, and every key the server reads, grouped by prefix."
order: 12
---

# Configuration

This reference lists every configuration key the dc server reads, grouped by prefix, with its default and its
meaning. It also tells how a key is set and what happens when a value is wrong. It is for people who run dc.
[Running dc](operations.md) tells how to run the image, and [Security](security.md) what the keys that protect
something are for.

## How a key is set

A key has a name, such as `data.collector.server.port`, and a value. The server reads its configuration once, when it
starts, and a change is seen at the next start. Many keys are read again by each [task](../glossary.md#task), from
the configuration the server started with, so a wrong value of such a key is found only when a task runs
([When a value is wrong](#when-a-value-is-wrong)).

Every key of dc starts with `data.collector.`. The keys of the rawdata client, which writes the topics, keep the
client's own names ([The content store](#the-content-store)). A key that nothing reads is not refused: a misspelt key
changes nothing and gives no message.

### The sources and their order

The server collects the keys from these sources, in this order. A later source wins over an earlier one.

1. The built-in defaults, the file `application-defaults.properties` inside the server.
2. A file `application-defaults.properties` in the working directory. In the image this is
   `/opt/dc/application-defaults.properties`, the image's own defaults.
3. The file `/conf/application-defaults.properties`.
4. The file `/conf/application.properties`.
5. The file `/conf/application-override.properties`.
6. The environment variables whose names start with `DC_`.
7. The system properties of the JVM.

A file that is not there is passed over. `/conf` is a volume of the image, so a folder of the machine is mounted
there. With three files in `/conf`, one can hold what every deployment shares and another what one deployment adds.

The check of specification files and the draft command of the image read the same sources, for the plug-ins' folder
alone. A dry run on the server reads only the keys of the headers dc adds and `data.collector.secret-headers`.

### Properties files

A properties file has one `key=value` on a line, and a line that starts with `#` is a comment. The file is read as
UTF-8, with the rules of Java's properties files: a backslash in a value is written twice, and spaces at the end of a
line belong to the value.

```properties
data.collector.http.contact=mailto:ops@example.com
data.collector.http.accept-language=en-GB, en;q=0.9
```

### Environment variables

The name of the variable is `DC_` and then the key exactly as it is written, with its dots, dashes and case:
`DC_data.collector.server.port` sets `data.collector.server.port`. A variable in upper case with `_` for the dots is
another key: `DC_HTTP_PORT` sets the key `HTTP_PORT`, which nothing reads.

In this run the server got `DC_HTTP_PORT=8080` and kept listening on 9990. The file `token.env` holds the three
variables of the server's token ([The server's token](security.md#the-servers-token)):

```console
$ docker run -d --name dc-config -p 127.0.0.1:9990:9990 \
    -v "$PWD/secrets:/dc-secrets:ro" --env-file token.env \
    -e DC_HTTP_PORT=8080 -e DC_data.collector.task.limit=100 \
    data-collector:dev
$ docker logs dc-config 2>&1 | grep -o 'Listening on .*'
Listening on 0.0.0.0:9990
```

Docker and Compose pass a variable with dots in its name as it is written. Some shells cannot `export` such a name;
`env 'DC_data.collector.server.port=9991' java ...` sets it for one command. A variable that is set and empty sets the
key to an empty value, which most keys take as not set.

### System properties

A system property has the name of the key, with no prefix, and wins over a variable and over the files. In the image,
a system property is given in the variable `JAVA_TOOL_OPTIONS`. In this run the variable gave the contact a valid
value, the system property gave it a wrong one, and the system property won:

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

The server ended with exit code 1.

### Values are literal

A value is taken as it is written. `${name}` in a value is not replaced by another key's value, and nothing in a value
is evaluated. One key cannot be defined from another.

### The form of a key

Every key of dc has one form. dc's build checks the first two rules for every key the server and its plug-ins read:

- It starts with `data.collector.`, and its parts between the dots are lower case words joined by `-`:
  `data.collector.limits.blocks-per-run`, never `blocksPerRun` or `blocks_per_run`.
- A key that holds a duration names no unit of time: `data.collector.http.request-timeout`, not
  `request-timeout-seconds`. Its value is an ISO-8601 duration, which says its unit itself.
- A key that holds a size in bytes has `bytes` in its name (`data.collector.http.max-body-bytes`), and its value is a
  number of bytes.
- A key that names a folder ends with `directory` (`data.collector.plugins.directory`), the word the secret stores use
  too.
- A key is named after what it holds: `data.collector.lmdb.directory` is the folder of the server's LMDB databases.

The keys that dc hands on to a library keep the library's names under dc's prefix: those under
`data.collector.secrets.` and `data.collector.safe.`, and each `secrets.` and `safe.` under another prefix. A key under
`data.collector.settings.`, `data.collector.credentials.` or `data.collector.connector.` holds a name that a
specification or a connector gives.

### The form of a value

- **A duration** is an ISO-8601 duration: `PT30S` is 30 seconds, `PT0.5S` half a second, `P7D` seven days. A value
  that is not one, or is below zero, is refused with the key's name.
- **A truth value** is `true` or `false`, and the keys that check it refuse any other value. A few keys, named in
  their rows, take `true` in any case as `true` and any other value as `false`.
- **A number** is a whole number. A size in bytes is written in bytes: `268435456` is 256 MiB.
- **A list** is separated by commas, or by commas or spaces where the key's row says so. The spaces around an entry
  are taken away, except in the CORS keys.
- **An empty value** is taken as not set by most keys, which then use their default.

### See which keys the server has

`GET /health?config` lists every key the server got, from every source, each value shown as `****`. A key that nothing
reads is listed too, so a misspelt key can be found there. In the run above, with `DC_HTTP_PORT=8080`:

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
The system properties of the JVM are among the keys too.

## The defaults the image ships

The server's built-in `application-defaults.properties` holds the defaults of the image and of a server started from
the build:

```properties
data.collector.server.host=0.0.0.0
data.collector.server.port=9990
data.collector.content.store=rawdata
rawdata.client.provider=memory
rawdata.postgres.consumer.prefetch-size=100
rawdata.postgres.consumer.prefetch-poll-interval-when-empty=1000
```

With these alone, the topics are kept in memory and are gone when the server stops. The image adds
`/opt/dc/application-defaults.properties`, which wins over the built-in defaults and loses to everything else:

```properties
data.collector.plugins.directory=/opt/dc/plugins
data.collector.lmdb.directory=/var/lib/dc/lmdb
data.collector.dump.directory=/var/lib/dc/storage
data.collector.specifications.directory=/var/lib/dc/specifications
```

A server started from the build, outside the image, has no such file: it loads no plug-ins and keeps its databases in
`lmdb` under its working directory. The image's log configurations and the arguments of `java` are files, not keys
([What is where](operations.md#what-is-where)). The stack of the repository sets its keys as `DC_` variables in its
compose files ([The stack](operations.md#the-stack)).

## The keys

The keys follow, by what they are for. Each table is headed by the prefix its keys share, and lists each key without
that prefix. "Default" is the value a key has when it is not set, and for most keys also when it is empty. "None"
means the key has no value and what it turns on is off.

## The server

The keys of the server itself: where it listens, its token, CORS, and what it logs.

### Address and port (`data.collector.server.*`)

These keys are read when the server starts.

| Key | Default | Meaning | Example |
|---|---|---|---|
| `host` | `0.0.0.0` | The address the server listens on. | `127.0.0.1` |
| `port` | `9990` | The port the server listens on. In the image, keep 9990 or publish the port you give. | `8080` |
| `max-body-bytes` | `16777216` (16 MiB) | The largest body of a task, a check, a dry run, a formatting, a draft or a stored text. A larger one is answered `413`. | `1048576` |

### Stored specifications and topic content (`data.collector.*`)

These keys are about what the [REST API](rest-api.md#stored-specifications) stores and reads. They are read when the
server starts.

| Key | Default | Meaning | Example |
|---|---|---|---|
| `specifications.directory` | none; `/var/lib/dc/specifications` in the image | The folder of the stored specifications, a file `<name>.dc` each. It is made at the first write. Without it, the endpoints of stored specifications answer `404`. | `/specifications` |
| `content.browse.encrypted` | `false` | `true` lets `/topics` give out the content of an encrypted content store as plain text, and lets `POST /specifications/probe` give out an answer of a source on a server with one. Any value but `true`, in any case, is `false`. | `true` |

In a container, mount the folder to keep the specifications when the container is made anew, and let the server's user
(uid 10001, or group 0) write it. With more than one instance of dc on one folder, `If-Match` guards a text against
the writers of one instance only.

### The server's token (`data.collector.server.authentication.*`)

Every endpoint requires the server's token, and the server does not start without it.
[The server's token](security.md#the-servers-token) tells how to make it and where to keep it.

| Key | Default | Meaning | Example |
|---|---|---|---|
| `provider` | `bearer` | The authenticator. The server has one, `bearer`. | `bearer` |
| `bearer.secret` | none | The name of the secret that holds the token, at least 32 bytes. | `bearer-token` |
| `secrets.provider` | none | The [secret store](security.md#secret-stores) the token is read from. | `mounted` |
| `secrets.*` | none | The secret store's own keys, given to it with this prefix's `data.collector.server.authentication.` taken off. | `secrets.mounted.directory=/dc-secrets` |
| `safe.*` | none | The [guarded memory](security.md#secrets-in-guarded-memory) the token is read into. | `safe.memory.lock=preferred` |

### CORS (`data.collector.server.cors.allow.*`)

CORS is off until `data.collector.server.cors.allow.origin` is set. [CORS and JMX](security.md#cors-and-jmx) tells
what it allows.

| Key | Default | Meaning | Example |
|---|---|---|---|
| `origin` | none | Regular expressions, separated by commas without spaces. An `Origin` one matches whole gets the CORS headers. | `https://app\.example\.com` |
| `methods` | `POST,GET,PUT,DELETE,HEAD` | The methods a browser may ask for, separated by commas without spaces. | `GET,PUT` |
| `headers` | `Content-Type,Authorization` | The request headers a browser may ask for, separated by commas without spaces. | `Content-Type,Authorization,X-Request-Id` |
| `credentials` | `false` | `true` adds `Access-Control-Allow-Credentials: true`. Any value but `true`, in any case, is `false`. | `true` |
| `max-age` | `PT15M` | How long a browser may keep a preflight's answer, sent in whole seconds. | `PT1M` |

In a properties file a backslash in `data.collector.server.cors.allow.origin` is written twice:
`https://app\\.example\\.com`.

### Logging and metrics (`data.collector.*`)

| Key | Default | Meaning | Example |
|---|---|---|---|
| `print-specification` | `false` | `true` logs the model of each specification a task runs. Any value but `true`, in any case, is `false`. | `true` |
| `metrics.jvm.disabled` | `false` | `true` leaves the JVM's and the process's metrics out of `/metrics`. Any value but `true`, in any case, is `false`. | `true` |

## Plug-ins

The server loads the plug-ins of others from one folder when it starts.

### The plug-ins' folder (`data.collector.plugins.*`)

| Key | Default | Meaning | Example |
|---|---|---|---|
| `directory` | `/opt/dc/plugins` in the image; none outside it | The folder of the plug-ins of others, one folder each. Without it, or without the folder, none is loaded. | `/opt/dc/plugins` |

A jar directly in the folder, or a plug-in that cannot be loaded, stops the start. The plug-ins the image ships need
no key ([Adding plug-ins](operations.md#adding-plug-ins)). The check of specification files and the draft command read
this key too. A plug-in may read keys of its own, which its documentation names.

## The content store

The content store writes the topics. These keys choose it, configure the rawdata client it writes through, and turn
on encryption.

### The store (`data.collector.content.*`)

| Key | Default | Meaning | Example |
|---|---|---|---|
| `store` | `rawdata` | The [content store](../glossary.md#content-store) the topics are written to: `rawdata`, `discarding`, or one a plug-in adds. An unknown name stops the start. | `discarding` |

### The rawdata client (`rawdata.*`)

The store `rawdata` writes through the rawdata client, whose keys keep the client's names.

| Key | Default | Meaning | Example |
|---|---|---|---|
| `client.provider` | `memory` | Where the client keeps the topics: `memory`, `discard`, `filesystem`, `postgres`, `gcs` or `s3`. | `filesystem` |
| `limits.max-position-bytes` | `2000` | The longest [position](../glossary.md#position), in UTF-8 bytes. | `4000` |
| `limits.max-publish-bytes` | `268435456` (256 MiB) | The most bytes one write carries, at most 512 MiB. It holds the longest position and 32 bytes more. | `134217728` |

### Reading from PostgreSQL (`rawdata.postgres.consumer.*`)

The rawdata client's provider `postgres` reads a topic with these keys.

| Key | Default | Meaning | Example |
|---|---|---|---|
| `prefetch-size` | `100` | The messages it fetches at once. | `500` |
| `prefetch-poll-interval-when-empty` | `1000` | The milliseconds between its polls of a topic that has nothing new. | `500` |

### The providers' own keys

Each provider of the rawdata client has keys of its own, and the server gives it every key it has. The compose setups
of the stack use these:

| Provider | Keys in the compose setups |
|---|---|
| `filesystem` | `filesystem.storage-folder` (the topics), `local-temp-folder` (writes before upload), `avro-file.max.seconds`, `avro-file.max.bytes`, `avro-file.sync.interval`, `listing.min-interval-seconds` |
| `postgres` | `postgres.driver.host`, `.port`, `.user`, `.password`, `.database` |
| `gcs` | `gcs.bucket-name`, `gcs.service-account.key-file`, `gcs.listing.min-interval-seconds`, `local-temp-folder`, the `avro-file.*` keys |
| `s3` | `s3.bucket-name`, `s3.region`, `s3.prefix`, `s3.listing.min-interval-seconds`, `local-temp-folder`, the `avro-file.*` keys |

`local-temp-folder` must outlive the process, so it is a folder of a volume. A recovery writes through a second store
with the same keys, which gets `local-temp-folder` with `-recovery` after it.

### Encryption of content (`data.collector.content.rawdata.encryption.*`)

The topics are encrypted when any key under this prefix is set, and then the server starts only with encryption.
[Encryption of content](security.md#encryption-of-content) tells how to make the keys and change them.

| Key | Default | Meaning | Example |
|---|---|---|---|
| `keys` | none | The names of the secrets that hold the content keys, newest first, separated by commas. | `content-key` |
| `secrets.provider` | none | The secret store the content keys are read from. | `mounted` |
| `secrets.*` | none | The store's own keys, with `data.collector.content.rawdata.encryption.` taken off. | `secrets.mounted.directory=/secrets` |
| `safe.*` | none | The guarded memory of the content keys. | `safe.memory.lock=preferred` |

A [journey](../glossary.md#journey) that gives a login its session, or types a secret, runs only when
`data.collector.content.rawdata.encryption.keys` is set.

## Tasks

A task's settings (`limit`, `read-ahead`, `debug`, `previous`) are given on `PUT /tasks`
([Task settings](rest-api.md#task-settings)). These keys are the defaults of the first three, checked when the server
starts. `previous` has no default.

### Task defaults (`data.collector.task.*`)

| Key | Default | Meaning | Example |
|---|---|---|---|
| `limit` | none: no limit | The [entry limit](../glossary.md#entry-limit) of a task, a whole number from 1. | `1000` |
| `read-ahead` | `0` | How many positions a feed may hold unreleased before it asks for its next page, from 0. | `5` |
| `debug` | `false` | `true` makes each task log every response it fetches, its body included, with secret values masked. | `true` |

### Workers (`data.collector.worker.*`)

| Key | Default | Meaning | Example |
|---|---|---|---|
| `threads` | the processors and 2 | The most items, entries or pieces of work a task works on at once. `-1` is the default too. | `20` |
| `item-batch` | `0` | The items of a response are started in batches of this many. `0` starts them without batches. | `100` |
| `stop-timeout` | `PT30S` | How long a stopping server waits for its tasks, then its checks, then its recoveries. | `PT1M` |

A value of `threads` under 1, other than `-1`, or one that is not a number makes `PUT /tasks` answer `500`.

## Values a specification reads

A specification reads a value of the configuration with `setting '<name>'`
([Values](../language/core.md#values) in the core of the language).

### Settings (`data.collector.settings.*`)

| Key | Default | Meaning | Example |
|---|---|---|---|
| `<name>` | none | The value of `setting '<name>'` in a specification. A step that needs a setting that is not set fails. | `acme.client-id=acme-orders` |

A setting is secret wherever it is used, so its value is masked in logs and answers. A password or a token is never a
setting: it is a `secret '<name>'`, read from a secret store ([Credentials and secrets](#credentials-and-secrets)).

## The HTTP client

These keys are read by each task, when it is made or when it starts. A header line of a source, a login or a request
takes the place of the `User-Agent` and the `Accept-Language` dc adds
([The headers dc adds](../language/api.md#the-headers-dc-adds)).

### Attempts and waits (`data.collector.http.*`)

| Key | Default | Meaning | Example |
|---|---|---|---|
| `connect-timeout` | `PT20S` | How long a connection may take to open. Above zero. | `PT10S` |
| `request-timeout` | `PT15S` | How long an attempt waits for its answer. A journey's steps have deadlines made from it too. | `PT1M` |
| `attempts` | `3` | How many attempts a request has. | `5` |
| `retry-wait` | `PT0.15S` | The wait after a failed attempt. | `PT0.5S` |
| `retry-after.max` | `PT5M` | The longest `Retry-After` dc waits for; a longer one fails the request, except at a host with a budget. | `PT1M` |
| `backoff.first` | `PT1S` | The most a request waits after its first busy answer without `Retry-After`, doubled after each, with full jitter. | `PT2S` |
| `backoff.max` | `PT1M` | The most a request waits after a busy answer without `Retry-After`. Not shorter than `backoff.first`. | `PT5M` |

A busy answer is a `429`, a `503` or a status of `busy when status`. At a host with a budget, a longer `Retry-After`
holds the budget until that time, and the next attempt waits for units within `data.collector.limits.budget-wait`. A
host is paused at most `data.collector.http.retry-after.max`.

### Bodies and headers (`data.collector.http.*`)

| Key | Default | Meaning | Example |
|---|---|---|---|
| `version` | `HTTP_2` | The HTTP version dc asks for: `HTTP_2` or `HTTP_1_1`, in any case. | `HTTP_1_1` |
| `max-body-bytes` | `268435456` (256 MiB) | The most decoded bytes of a body dc holds whole, from 1 to `2147483639`. More fails with `response.too-large`. | `67108864` |
| `max-stream-bytes` | `8589934592` (8 GiB) | The most decoded bytes of a body an item stream is read from, in its file. | `1073741824` |
| `user-agent` | none | A `User-Agent` that replaces dc's whole value. | `acme-collector/1.0` |
| `contact` | none | An `http`, `https` or `mailto:` URL, added to dc's `User-Agent` as `(+<contact>)`. Checked at the start. | `mailto:ops@example.com` |
| `accept-language` | none: no header | The `Accept-Language` dc sends, a list of language ranges. Checked at the start. | `en-GB, en;q=0.9` |
| `host-mapping` | none | `origin=baseURL` pairs, separated by `;`, that send an origin's requests to another base URL. | `https://api.example.com=http://acme` |

`data.collector.secret-headers` names more headers whose values are masked in logs and manifests, separated by commas
(default none; example `X-Acme-Ident`). Some headers are masked without it
([What never reaches a log or an answer](security.md#what-never-reaches-a-log-or-an-answer)).

`host-mapping` is for tests and for the documentation's stand-in: the setup `acme` sends `https://api.example.com` to
the stand-in this way ([The Acme stand-in](../../examples/compose/acme/README.md)). The manifest and a failure keep the
URL the specification asked for, and the server logs a warning when the key is set.

## Redirects and the address guard

dc follows each redirect itself and asks the [address guard](../glossary.md#address-guard) about every hop.
[The address guard](security.md#the-address-guard) tells what it refuses and why.

### Redirects and addresses (`data.collector.http.*`)

| Key | Default | Meaning | Example |
|---|---|---|---|
| `redirects.max` | `10` | The most redirects a request follows. `0` follows none, and the redirect is the answer. | `5` |
| `allowed-addresses` | none | Private blocks, addresses and host names dc may reach for a host the text does not write, separated by commas or spaces. | `10.20.0.0/16, intranet.example.com` |

## Limits per host

Every request takes a place at its host's gate in the [host limiter](../glossary.md#host-limiter). The text of a
specification sets the caps of its hosts, and these keys are the operator's.
[Limits per host](limits.md) tells how the limiter works.

### Blocks and budgets (`data.collector.limits.*`)

| Key | Default | Meaning | Example |
|---|---|---|---|
| `block-cool-down` | `PT15M` | How long a [block](../glossary.md#block) fails the requests to its host. | `PT1H` |
| `wait-for-block` | `false` | `true` makes an attempt to a blocked host wait out the cool-down. A run's last block fails it anyway. | `true` |
| `blocks-per-run` | `2` | The blocks of a host a run meets that end its work on that host, from 1. | `1` |
| `budget-wait` | `PT1H` | The longest a request waits for units of a [budget](../language/api.md#budgets-and-costs); longer ends the run's work on the host. | `PT6H` |
| `forget` | `P7D` | How long after its last block the ceiling a block left rises again. Above zero. | `P1D` |
| `idle` | `PT10M` | How long a host no run uses keeps its gate before it is dropped from memory. | `PT30M` |

### The store of host state (`data.collector.limits.*`)

The [store of host state](../glossary.md#store-of-host-state) keeps what the limiter learned and the blocks in force
across restarts. These keys are read when the server starts.

| Key | Default | Meaning | Example |
|---|---|---|---|
| `store` | `local` | `local`, in the server's LMDB, or a store a plug-in gives, such as `postgres`. | `postgres` |
| `hosts-kept` | `10000` | The most hosts the store keeps; the one written longest ago is dropped first. | `50000` |
| `egress` | none | The name of the network this server sends from: up to 100 letters, digits, `.`, `_`, `:`, `/` or `-`. | `nat-gw-1` |
| `lease` | `PT10S` | How often a server renews its leases on a shared store, from `PT0.001S` to `PT1H`. | `PT5S` |

A host whose budget instances share now is never dropped for `hosts-kept`. Servers that share a store and an egress
share each host's budget, and need clocks in step ([Several instances](operations.md#several-instances-postgres)).

### The store `postgres` (`data.collector.limits.postgres.*`)

The store `postgres` is a plug-in that the image ships, used only when `data.collector.limits.store` names it. A
required key that is missing, or a value it refuses, stops the start.

| Key | Default | Meaning | Example |
|---|---|---|---|
| `host` | none (required) | The database server's host name or address. | `db.example.com` |
| `port` | `5432` | Its port. | `5433` |
| `database` | none (required) | The database. | `dc` |
| `user` | none (required) | The user. | `dc` |
| `schema` | the user's search path | The schema of the tables, in lower case. | `dc_limits` |
| `ssl-mode` | `verify-full` | `verify-full` (the chain and the host name), `verify-ca` or `disable`. | `verify-ca` |
| `ssl-root-cert` | the JVM's trust store | The file of the certificates that sign the database server's. | `/certs/db-ca.pem` |
| `timeout` | `PT5S` | How long a connection, and a statement on it, may take. Above zero. | `PT10S` |
| `password` | none: no password | The name of the secret that holds the password. It needs `secrets.provider`. | `limits-db-password` |
| `secrets.provider` | none | The secret store the password is read from. | `mounted` |
| `secrets.*` | none | The store's own keys, with `data.collector.limits.postgres.` taken off. | `secrets.mounted.directory=/secrets` |
| `safe.*` | none | The guarded memory of the password. | `safe.memory.lock=preferred` |

It also reads `data.collector.limits.hosts-kept` and `data.collector.limits.lease`.

## Crawls

These keys are read by each [crawl](../glossary.md#crawl) when it starts. [Crawling a site](crawling.md) tells how
they work in a crawl.

### Crawl limits (`data.collector.crawl.*`)

| Key | Default | Meaning | Example |
|---|---|---|---|
| `max-pages` | `10000` | The most entries of a crawl whose text says none, and the most a text may say. | `50000` |
| `max-crawl-delay` | `PT30S` | The longest `crawl-delay` of a `robots.txt` a crawl keeps to; a longer one fails the run. | `PT1M` |
| `failures-in-a-row` | `10` | The entries in a row, in the frontier's order, that failed with no answer, a 5xx or a 429, at which the run fails. | `25` |
| `robots-override-hosts` | none | The hosts on which a crawl's `robots allow` may apply, exact or `*.example.com`, separated by commas. | `www.example.com` |

[The override for a site of your own](crawling.md#the-override-for-a-site-of-your-own) tells what
`robots-override-hosts` lifts.

### Hosts with no limits (`data.collector.limits.crawl-default.*`)

| Key | Default | Meaning | Example |
|---|---|---|---|
| `at-once` | `2` | The most attempts at once at a host of a crawl's scope that the text declares no limits for. | `4` |
| `spacing` | `PT0.5S` | The least time between two starts at such a host. | `PT1S` |

## Connectors

These keys are read by each run of a [connector](../glossary.md#connector) when it starts.
[What a walk stores](connectors.md#what-a-walk-stores) and [Checkpoints](connectors.md#checkpoints) tell how they are
used.

### Checkpoints (`data.collector.walk.*`)

| Key | Default | Meaning | Example |
|---|---|---|---|
| `checkpoint-records` | `256` | The records of a walk's commits after which its whole state is written to the page topic, from 1. | `1000` |
| `checkpoint-bytes` | `1048576` (1 MiB) | The most bytes of one record of a checkpoint; a larger state takes more records. From 1. | `4194304` |

A checkpoint is also written when the commits since the last wrote as much as the whole state, and at the end of each
pass.

### A connector's own keys (`data.collector.connector.*`)

| Key | Default | Meaning | Example |
|---|---|---|---|
| `<name>.<key>` | none | A key of the connector `<name>`'s own. It asks for `<key>` alone and is given no other key. | `acme.page-size=50` |

A connector's documentation names its keys.

## The browser fetcher and Chromium

The fetcher `browser` reads these keys when a run first uses it, and at least one list of endpoints is set.
[The browsers](operations.md#the-browsers) tells how to run Lightpanda and Chromium beside dc.

### Browsers (`data.collector.browser.*`)

| Key | Default | Meaning | Example |
|---|---|---|---|
| `endpoints` | none | The DevTools endpoints of the Lightpanda browsers, `ws` or `wss` URLs, separated by commas or spaces. | `ws://browser-1:9222/` |
| `slots-per-endpoint` | `5` | The pages each Lightpanda renders at once, from 1. Lightpanda's `--cdp-max-connections` is the same. | `3` |
| `page-requests` | `100` | The most requests a page may make besides its document. `0` lets a page make none. | `50` |
| `chromium.endpoints` | none | The DevTools servers of the Chromium browsers of journeys, `http` URLs with a host and a port. | `http://chromium:9222` |
| `chromium.egress-proxy` | none: no session opens | The `http` URL of the [egress proxy](security.md#a-journeys-network) a session goes out through. | `http://egress:3128` |

Each Chromium endpoint takes one session at a time.

### Journeys (`data.collector.journey.*`)

| Key | Default | Meaning | Example |
|---|---|---|---|
| `allowed-origins` | none: every journey in a browser is refused | The origins a journey's browser may open, separated by commas. | `https://login.example.com,https://www.example.com` |

A journey by requests does not read it. [A journey's network](security.md#a-journeys-network) tells why.

## Credentials and secrets

A `secret '<name>'` of a specification and a login's credentials are read from the secret store these keys name, and
go only where the operator binds them. [Security](security.md) tells the rules, and [Logins](logins.md) shows them in
use.

### The specifications' secret store (`data.collector.*`)

| Key | Default | Meaning | Example |
|---|---|---|---|
| `secrets.provider` | none: a run that reads a secret fails | The [secret store](security.md#secret-stores) of the runs' secrets. | `mounted` |
| `secrets.*` | none | The store's own keys, given to it with `data.collector.` taken off. | `secrets.mounted.directory=/secrets` |
| `safe.*` | none | The guarded memory of the runs' secrets. | `safe.memory.lock=preferred` |

### Bindings (`data.collector.credentials.*`)

| Key | Default | Meaning | Example |
|---|---|---|---|
| `<name>.origins` | none: the secret is refused | The origins a `secret '<name>'` may go to, or a signer's key `<name>` may sign for, separated by commas or spaces. | `https://api.example.com` |
| `<name>.issuers` | none: the credential goes to no issuer | The issuers an `oauth` login's credential `<name>` may go to, separated by commas or spaces. | `https://login.example.com` |

`<name>` is the name the specification gives, and may hold dots. A run that names a secret with no binding is refused
before it sends anything ([Secrets in a specification](security.md#secrets-in-a-specification),
[A login's credentials](security.md#a-logins-credentials-and-their-issuers)).

## Client certificates

A specification that names a certificate bundle gets it from a folder or from a secret store. A specification that
names one when neither is configured is refused. [Client certificates](security.md#client-certificates) tells how to
lay out each.

### A folder of bundles (`data.collector.certs.*`)

| Key | Default | Meaning | Example |
|---|---|---|---|
| `directory` | none | A folder whose subfolders are bundles, each with its `secret.properties`. Read when no secret store is set. | `/certs` |

### A bundle in a secret store (`data.collector.ssl-bundle.*`)

| Key | Default | Meaning | Example |
|---|---|---|---|
| `secrets.provider` | none | The secret store that holds one bundle. When it is set, the folder is not read. | `google-secret-manager` |
| `secrets.*` | none | The store's own keys, with `data.collector.ssl-bundle.` taken off. | `secrets.project-id=acme-project` |
| `safe.*` | none | The guarded memory of the bundle. | `safe.memory.lock=preferred` |
| `name` | none | The name of the bundle, as the specification names it. | `acme-client` |
| `public-certificate` | none | The name of the secret that holds the certificate, in PEM. | `acme-client-certificate` |
| `private-certificate` | none | The name of the secret that holds its private key, in PEM. | `acme-client-key` |
| `passphrase` | none | The name of the secret that holds the passphrase of an encrypted key. | `acme-client-passphrase` |
| `trust-certificates` | none: the JVM's trust store | The name of the secret that holds the servers' CA certificates in PEM. Once set, it must be there. | `acme-client-ca` |

## The server's databases, the integrity check, recovery and the dump

[Integrity check and recovery](operations.md#integrity-check-and-recovery) and
[A topic as files](operations.md#a-topic-as-files) tell how these are used.

### LMDB databases (`data.collector.lmdb.*`)

| Key | Default | Meaning | Example |
|---|---|---|---|
| `directory` | `/var/lib/dc/lmdb` in the image; `lmdb` outside it | The folder of the topics' indexes and the local store of host state. A path that starts with `.` gets `lmdb` added. | `/data/lmdb` |
| `max-bytes` | `52428800` (50 MiB) | The most bytes each of those databases may grow to, at least 1 MiB. | `209715200` |

### The integrity check (`data.collector.integrity-check.*`)

| Key | Default | Meaning | Example |
|---|---|---|---|
| `timeout` | `PT15S` | How long the check waits for the next message of a topic before it ends. | `PT1M` |

### A topic as files (`data.collector.dump.*`)

| Key | Default | Meaning | Example |
|---|---|---|---|
| `enabled` | `false` | `true` writes the messages of one topic to files as they are stored. Any value but `true`, in any case, is `false`. | `true` |
| `topic` | none | The topic to write. Without a valid topic name nothing is written, and a warning is logged. | `acme-orders` |
| `directory` | `/var/lib/dc/storage` in the image; none outside it | The folder the files go to. Empty is `storage` in the working directory; not set, nothing is written. | `/rawdata/dump` |

## When a value is wrong

A wrong value is found in one of three places: when the server starts, when a task is made, or when a task starts.
The message names the key and what it takes, and does not show the value, except for the keys this section names.

### At the start

The server checks these keys when it starts, and does not start with a wrong one: the server's token and its secret
store, `data.collector.server.port` and `.max-body-bytes`, `data.collector.worker.stop-timeout`,
`data.collector.integrity-check.timeout`, the three task defaults, `data.collector.http.contact` and
`.accept-language`, the plug-ins' folder, the content store and its encryption, the CORS keys when CORS is on, and the
store of host state. The keys of the store are `data.collector.limits.forget`, `.egress`, `.lease` and `.hosts-kept`,
with `data.collector.lmdb.max-bytes` for `local` or the keys of `postgres`. The JVM ends with exit code 1, and the
message is the last `Caused by` of the log:

```console
$ docker run --rm --name dc-config -v "$PWD/secrets:/dc-secrets:ro" \
    --env-file token.env -e DC_data.collector.task.limit=abc \
    data-collector:dev
...
Caused by: java.lang.IllegalArgumentException: The configuration key data.collector.task.limit takes a whole number from 1
```

A file in `/conf` is checked the same way. With `data.collector.http.contact=ops@example.com`, which has no `mailto:`,
in `/conf/application.properties`:

```text
Caused by: java.lang.IllegalArgumentException: data.collector.http.contact is not an http or https URL or a mailto: address, without spaces, parentheses or a backslash
```

A store of host state the server does not have stops the start too:

```console
$ docker run --rm --name dc-config -v "$PWD/secrets:/dc-secrets:ro" \
    --env-file token.env -e DC_data.collector.limits.store=redis \
    data-collector:dev
...
Exception in thread "main" java.lang.IllegalArgumentException: data.collector.limits.store names no store of host state this server has; it has local and postgres
```

Not finished: two keys checked at the start show a wrong value and do not name the key. A value of
`data.collector.server.port` that is not a whole number fails with `NumberFormatException: For input string: "..."`.
A regular expression in `data.collector.server.cors.allow.origin` that does not compile fails with a
`PatternSyntaxException`, whose message quotes the expression.

### When a task is made

These keys are read when `PUT /tasks` makes a task: `data.collector.http.allowed-addresses`,
`data.collector.credentials.<name>.origins`, `data.collector.http.version`, `.host-mapping` and `.connect-timeout`,
`data.collector.worker.threads`, and the client certificates. A wrong value makes `PUT /tasks` answer `500` with no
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

The other keys of a task are read when its run starts: the HTTP client's waits, attempts and body limits, the headers
dc adds, the redirects, the limiter's keys, the crawl's and the walk's keys, a journey's origins and the browser's
keys. `PUT /tasks` answers `201`, the task fails at once, and the log says why. With
`data.collector.http.redirects.max=-1`, the same request answered `201`, and the log said, without the time and
the thread:

```text
ERROR WorkerService - Completed worker: [FAILED] 01a26f6c-7ea1-730f-8ab7-e2f8be29a5b1
ERROR WorkManager - Worker failed: java.util.concurrent.CompletionException: java.lang.IllegalArgumentException: data.collector.http.redirects.max is under 0
```

Not finished: a wrong value of a key that is read when a task is made or starts does not stop the server's start, so
it is found only by the first task. Check a new configuration with a short task, such as one with `limit=1`.

Not finished: a few keys show a wrong value in the log and do not name the key. A value that is not a whole number of
`data.collector.http.attempts`, `data.collector.http.redirects.max`, `data.collector.worker.threads`,
`data.collector.worker.item-batch` or `data.collector.limits.blocks-per-run` fails with `NumberFormatException`, and
so does a value that is set and empty. A value of `data.collector.http.version` that is not a version fails with
`No enum constant ...` and the value. A wrong `rawdata.limits.max-position-bytes` or `rawdata.limits.max-publish-bytes`
is shown in the message that names it. With `data.collector.http.attempts=three`:

```text
ERROR WorkManager - Worker failed: java.util.concurrent.CompletionException: java.lang.NumberFormatException: For input string: "three"
```

### A key that is spelled wrong

The server takes every key it is given and reads only those it knows. A key that is spelled wrong, or a variable
written in upper case, gives no message and leaves the default in place.
[See which keys the server has](#see-which-keys-the-server-has) shows how to find it.
