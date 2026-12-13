---
title: "Configuration"
description: "How a key is set, the files the image ships, and every key with its default and meaning."
order: 9
section: Reference
---

# Configuration

This document tells how the Data Collector (dc) server is configured and lists every key it reads: what the key
means, its default and an example. It also shows the files the image ships, the compose setups of the repository,
and what happens when the server is given a value that is wrong. It is for people who run dc.

[Getting started](getting-started.md) shows how to build the image and start it. The commands in this document start
the debug image built from the repository, here tagged `data-collector:dev` as [Operations](operations.md#the-image)
tells, and publish its port 9990 on another port of the machine. A key that protects something, such as the server's
token or a credential's binding, gets one line here and a link to [Security](security.md), which tells what the key
protects and how to set it up.

## How a key is set

A key has a name, such as `data.collector.server.port`, and a value. The server reads its configuration once, when it
starts. A change is seen at the next start. Many keys are read again by each [task](../glossary.md#task), from the
configuration the server started with, so a wrong value of such a key is found only when a task runs
([When a value is wrong](#when-a-value-is-wrong)).

Every key of dc starts with `data.collector.`. The keys of the rawdata client and its providers
(`rawdata.client.provider`, `filesystem.*`, `local-temp-folder`, `avro-file.*`, `listing.*`, `postgres.*`,
`rawdata.postgres.*`, `gcs.*`, `s3.*`) and the limits of a topic (`rawdata.limits.*`) are the library's, and keep its
names. A key that no one reads is not refused: a misspelt key is left out without a word, so check the name against
this document.

The check of specification files ([Operations](operations.md#checking-a-specification-file)) and the draft command
([Drafting from an API document](drafts.md#the-command)) of the image read the same sources, for the plug-ins' folder
alone. A dry run on the server (`POST /specifications/dry-run`) reads only the keys of the headers dc adds and
`data.collector.secret-headers` ([REST API](rest-api.md#try-one-page)).

### The sources and their order

The server collects the keys from these sources, in this order. A later source wins over an earlier one.

1. The built-in defaults, the file `application-defaults.properties` inside the server.
2. A file `application-defaults.properties` in the working directory. In the image the working directory is
   `/opt/dc`, and this file holds the image's own defaults ([The files the image ships](#the-files-the-image-ships)).
3. The file `/conf/application-defaults.properties`.
4. The file `/conf/application.properties`.
5. The file `/conf/application-override.properties`.
6. The environment variables whose names start with `DC_`.
7. The system properties of the JVM.

The paths that start with `/conf` are absolute, inside the image and outside it. A file that is not there is passed
over. `/conf` is a volume of the image, so a folder of the machine is mounted there. With three files, one file can
hold what every deployment shares and another what one deployment adds: the service's keys in
`application.properties`, say, and a deployment's own in `application-override.properties`.

### The properties files

A properties file has one key on a line, `key=value`. A line that starts with `#` is a comment. The file is read as
UTF-8, with the rules of Java's properties files: a backslash in a value is written twice, and spaces at the end of a
line belong to the value.

```properties
data.collector.http.contact=mailto:ops@example.no
data.collector.http.accept-language=nb-NO, nb;q=0.9, en;q=0.8
```

The server does not tell about a key it does not know. A key that is spelled wrong changes nothing and gives no
message. [See which keys the server has](#see-which-keys-the-server-has) shows how to list the keys it got.

### Environment variables

The name of the variable is `DC_` and then the key exactly as it is written, with its dots, dashes and case. The
server takes away `DC_` and keeps the rest as the key.

| Key | Variable |
|---|---|
| `data.collector.server.port` | `DC_data.collector.server.port` |
| `data.collector.task.limit` | `DC_data.collector.task.limit` |
| `data.collector.limits.crawl-default.at-once` | `DC_data.collector.limits.crawl-default.at-once` |

A variable in upper case with `_` for the dots is another key: `DC_HTTP_PORT` sets the key `HTTP_PORT`, which nothing
reads. In this run the server got `DC_HTTP_PORT=8080` and kept listening on 9990. The file `token.env` holds the
three variables of the server's token ([In the image](#in-the-image)):

```console
$ docker run -d --name dc-config -p 127.0.0.1:19935:9990 -v "$PWD/secrets:/dc-secrets:ro" \
    --env-file token.env -e DC_HTTP_PORT=8080 -e DC_data.collector.task.limit=100 data-collector:dev
$ docker logs dc-config 2>&1 | grep -o 'Listening on .*'
Listening on 0.0.0.0:9990
```

Docker and Compose pass a variable with dots in its name as it is written. Some shells cannot set such a name with
`export`; `env 'DC_data.collector.server.port=9991' java ...` sets it for one command.

A variable that is set and empty sets the key to an empty value. Most keys take an empty value as not set.

### System properties

A system property has the name of the key, with no prefix. It wins over a variable and over the files. Where the
command that starts the JVM cannot be changed, as in the image, a system property is given in the variable
`JAVA_TOOL_OPTIONS`. The JVM then prints `Picked up JAVA_TOOL_OPTIONS:` and the options as its first line. In this
run the variable gave the contact a valid value, the system property gave it a wrong one, and the system property
won:

```console
$ docker run --rm --name dc-config -v "$PWD/secrets:/dc-secrets:ro" --env-file token.env \
    -e DC_data.collector.http.contact=mailto:ops@example.no \
    -e JAVA_TOOL_OPTIONS=-Ddata.collector.http.contact=ops@example.no data-collector:dev
Picked up JAVA_TOOL_OPTIONS: -Ddata.collector.http.contact=ops@example.no
...
Caused by: java.lang.IllegalArgumentException: data.collector.http.contact is not an http or https URL or
  a mailto: address, without spaces, parentheses or a backslash
```

The server ended with exit code 1. A line of a message that is longer than this page is wrapped here, with two spaces
before its next part.

### Values are literal

A value is taken as it is written. `${name}` in a value is not replaced by another key's value, and nothing in a value
is evaluated. A value that holds `${` keeps it. One key cannot be defined from another.

### The form of a key

Every key of dc has one form. dc's build checks the first two rules for every key the server and its plug-ins read:

- It starts with `data.collector.`, and its parts between the dots are lower case words joined by `-`:
  `data.collector.limits.blocks-per-run`, never `blocksPerRun` or `blocks_per_run`.
- A key that holds a duration names no unit of time (`data.collector.http.request-timeout`, not `...timeout.seconds`
  or `...InMillis`). Its value is one ISO-8601 duration, which says its unit itself: `PT15S`, `PT0.15S`, `P7D`.
- A key that holds a size in bytes says so with `bytes` in its name (`data.collector.http.max-body-bytes`), and its
  value is a number of bytes.
- A key that names a folder ends with `directory` (`data.collector.plugins.directory`). The secret stores, whose keys
  dc hands on, name their folder `directory` (`data.collector.secrets.mounted.directory`), so dc's keys use the same
  word.
- A key is named after what it holds. `data.collector.lmdb.directory` is the folder of the server's LMDB databases:
  the topics' indexes and the local store of host state.

The keys that dc hands on to a library keep the library's names under dc's prefix: those under
`data.collector.secrets.`, `data.collector.safe.` and each `...secrets.` and `...safe.` of a part, such as
`data.collector.ssl-bundle.secrets.project-id`. A key of `data.collector.settings.`, `data.collector.credentials.` and
`data.collector.connector.` holds a name a specification or a connector gives.

### The form of a value

- A duration is an ISO-8601 duration: `PT30S` is 30 seconds, `PT0.5S` half a second, `PT5M` five minutes, `P7D`
  seven days. Spaces around it are taken away. A value that is not one, or is below zero, is refused with the key's
  name.
- A truth value is `true` or `false`. The keys that check it refuse any other value. A few keys, named in their
  rows, take `true` in any case as `true` and any other value as `false`.
- A number is a whole number. A size in bytes is written in bytes: `268435456` is 256 MiB.
- A list is separated by commas, or by commas or spaces where the key's row says so. The spaces around an entry are
  taken away, except in the CORS keys.
- A value can be empty. Most keys take an empty value as not set and use their default.

### In the image

In the image the server runs in `/opt/dc` as the user 10001, and listens on port 9990. A variable is given with `-e`
or `--env-file`. The files of `/conf` are mounted from a folder, and the user 10001 must be able to read them. The
server does not start without its token ([Security](security.md#the-servers-token)). In the runs of this document the
file `token.env` names a folder of secret files mounted on `/dc-secrets` and the secret that holds the token:

```properties
DC_data.collector.server.authentication.secrets.provider=mounted
DC_data.collector.server.authentication.secrets.mounted.directory=/dc-secrets
DC_data.collector.server.authentication.bearer.secret=bearer-token
```

With a folder `conf` that holds an `application.properties`:

```sh
docker run -d --name dc -p 127.0.0.1:9990:9990 \
  -v "$PWD/conf:/conf:ro" -v "$PWD/secrets:/dc-secrets:ro" --env-file token.env \
  data-collector:dev
```

Keep `data.collector.server.port` at 9990 in the image, or publish the port it is given instead.
[Operations](operations.md#the-configuration-of-a-container) tells more about the image and its folders.

### See which keys the server has

`GET /health?config` lists every key the server got, from every source, each value shown as `****`. A key that
nothing reads is listed too, so a key spelled wrong can be found there. The system properties of the JVM are among
the keys. In the run above, with `DC_HTTP_PORT=8080`:

```console
$ export TOKEN=$(cat secrets/bearer-token)
$ curl -s -H "Authorization: Bearer $TOKEN" 'http://127.0.0.1:19935/health?config' \
    | jq '.configuration | {"data.collector.server.port", "data.collector.task.limit", HTTP_PORT, HOME}'
```

```json
{
  "data.collector.server.port": "****",
  "data.collector.task.limit": "****",
  "HTTP_PORT": "****",
  "HOME": "****"
}
```

The image sets the variable `DC_HOME=/opt/dc` for itself, so the list also has the key `HOME`, which nothing reads.

## The files the image ships

### The built-in defaults

The server's built-in `application-defaults.properties` has these keys. They are the defaults of the image and of a
server started from the build.

| Key | Value | What it does |
|---|---|---|
| `data.collector.server.host` | `0.0.0.0` | The server listens on every address of the machine. |
| `data.collector.server.port` | `9990` | The port the server listens on. |
| `data.collector.content.store` | `rawdata` | The [content store](../glossary.md#content-store) is rawdata-client. |
| `rawdata.client.provider` | `memory` | rawdata-client keeps the topics in memory. Nothing is left when the server stops. |
| `rawdata.postgres.consumer.prefetch-size`, `.prefetch-poll-interval-when-empty` | `100`, `1000` | How that provider reads a topic. |

### The image's defaults

The image adds `/opt/dc/application-defaults.properties`, which wins over the built-in defaults and loses to
everything in `/conf`, the variables and the system properties:

| Key | Value | What it does |
|---|---|---|
| `data.collector.plugins.directory` | `/opt/dc/plugins` | The folder of the [plug-ins](../glossary.md#plug-in) of others. It is empty in the image, which has dc's own plug-ins beside the server. |
| `data.collector.lmdb.directory` | `/var/lib/dc/lmdb` | The folder of the server's LMDB databases: the indexes of the integrity check and the local store of host state. |
| `data.collector.dump.directory` | `/var/lib/dc/storage` | Where a dump of a topic to files goes, when one is turned on. |

`/opt/dc` belongs to root and the server cannot write there. What the server writes goes under `/var/lib/dc` or
`/rawdata`. A server started from the build, outside the image, has no such file in its working directory: it loads
no plug-ins, and keeps its indexes in `lmdb` under the working directory.

The image also holds the logging configurations (`log4j2.xml` and `log4j2-check.xml` inside the server, and
`/opt/dc/log4j2-logstash.xml`) and the arguments of `java` (`/opt/dc/java.args` for the server, `/opt/dc/check.args`
for the check of specification files and `/opt/dc/draft.args` for the draft command). They are not configuration
keys. [Operations](operations.md#logs) tells how logging is chosen and how the check is run.

### The stack of the repository

The stack of `data-collector-server/compose.yaml` ([Operations](operations.md#the-stack)) sets its configuration as
`DC_` variables in the compose file: the token with the three variables of [In the image](#in-the-image), the
`filesystem` provider of rawdata-client under `/rawdata`, the certificate folder `/certs` and the browser. Each of its
setups (`compose.postgres.yaml`, `compose.encrypted.yaml`, `compose.gcs.yaml`, `compose.s3.yaml`) sets the keys of its
provider or of the encryption the same way. It mounts `data-collector-server/local/conf` on `/conf`, so keys of your
own go in `local/conf/application.properties`; a `DC_` variable of the compose file wins over the file. It mounts
`local/secrets/specs` on `/secrets` for the secrets of specifications, and sets no secret store for them: a stack
whose specifications read a secret names one in that file, such as `data.collector.secrets.provider=mounted` and
`data.collector.secrets.mounted.directory=/secrets`. The examples of `examples/compose` (a crawl and a journey) have a
`conf/application.properties` of their own, with the keys of the browsers.

[Security](security.md) shows a client certificate bundle from Google Secret Manager and a `secret` bound to its
origins.

## The keys

These are the keys the server and its parts read, by what they are for. "Default" is the value the key has when it
is not set, and for most keys also when it is set and empty. "None" means the key has no value and what it turns on
is off.

### The server

| Key | Default | Meaning | Example |
|---|---|---|---|
| `data.collector.server.host` | `0.0.0.0` (built-in defaults) | The address the server listens on. | `127.0.0.1` |
| `data.collector.server.port` | `9990` (built-in defaults) | The port the server listens on. The server does not start without it. | `8080` |
| `data.collector.server.max-body-bytes` | `16777216` (16 MiB) | The largest body of `PUT /tasks`, `POST /specifications/validate` and `POST /specifications/dry-run`, in bytes. A larger body is answered `413` and is not read. | `1048576` |
| `data.collector.worker.stop-timeout` | `PT30S` | When the server stops, it cancels the running tasks, recoveries and integrity checks and waits this long for them to end. | `PT1M` |
| `data.collector.print-specification` | `false` | `true` logs the model of each specification a task runs. Any value but `true`, in any case, is `false`. | `true` |
| `data.collector.metrics.jvm.disabled` | `false` | `true` leaves the metrics of the JVM and the process out of `/metrics`. Any value but `true`, in any case, is `false`. | `true` |

### The server's token

Every endpoint requires the server's token. [Security](security.md#the-servers-token) tells how to make it and where
to keep it.

| Key | Default | Meaning |
|---|---|---|
| `data.collector.server.authentication.provider` | `bearer` | The authenticator. The server has one, `bearer`. |
| `data.collector.server.authentication.bearer.secret` | none | The name of the secret that holds the token, at least 32 bytes. The server does not start without it. |
| `data.collector.server.authentication.secrets.provider` | none | The secret store the token is read from ([Security](security.md#secret-stores)). |
| `data.collector.server.authentication.secrets.*` | none | The secret store's own keys, given to it with `data.collector.server.authentication.` taken off, such as `data.collector.server.authentication.secrets.mounted.directory`. |
| `data.collector.server.authentication.safe.*` | none | The guarded memory the token is read into ([Security](security.md#secrets-in-guarded-memory)). |

### CORS

CORS is off until `data.collector.server.cors.allow.origin` is set. [Security](security.md#cors-and-jmx) tells when to
turn it on.

| Key | Default | Meaning | Example |
|---|---|---|---|
| `data.collector.server.cors.allow.origin` | none | The web pages that may call the server from a browser: regular expressions, separated by commas without spaces. An `Origin` that one of them matches as a whole gets the CORS headers. | `https://app\.example\.no` |
| `data.collector.server.cors.allow.methods` | `POST,GET,PUT,DELETE,HEAD` | The methods a browser may ask for, separated by commas without spaces. | `GET,PUT` |
| `data.collector.server.cors.allow.headers` | `Content-Type,Authorization` | The request headers a browser may ask for, separated by commas without spaces. | `Content-Type,Authorization,X-Request-Id` |
| `data.collector.server.cors.allow.credentials` | `false` | `true` adds `Access-Control-Allow-Credentials: true`. Any value but `true`, in any case, is `false`. | `true` |
| `data.collector.server.cors.allow.max-age` | `PT15M` | How long a browser may keep the answer to a preflight, sent in whole seconds. | `PT1M` |

In a properties file a backslash in `data.collector.server.cors.allow.origin` is written twice:
`https://app\\.example\\.no`.

### Plug-ins

| Key | Default | Meaning | Example |
|---|---|---|---|
| `data.collector.plugins.directory` | `/opt/dc/plugins` in the image; none outside it | The folder of the plug-ins of others. Each folder in it is one plug-in, its jar and its libraries. No plug-in is loaded from it when the key is not set or the folder is not there. A jar directly in the folder, or a plug-in that cannot be loaded, stops the start. | `/opt/dc/plugins` |

The image has dc's own plug-ins beside the server, and they need no key: the content stores `rawdata` and
`discarding`, the store of host state `postgres`, the query language `css`, the fetcher `browser`, the connector
`sharepoint` and the OData and OpenAPI readers of API documents (`odata`, `openapi`).
[Operations](operations.md#adding-plug-ins) tells how to add a plug-in. The check of specification files and the draft
command of the image read this key too, so they work with the plug-ins the server has. A plug-in may read keys of its
own, which its documentation names.

### The content store

| Key | Default | Meaning | Example |
|---|---|---|---|
| `data.collector.content.store` | `rawdata` (built-in defaults) | The content store the topics are written to. The image has `rawdata`, and `discarding`, which takes every write and keeps nothing. A plug-in may add another. A name the server does not have stops the start. | `rawdata` |
| `rawdata.client.provider` | `memory` (built-in defaults) | Where rawdata-client keeps the topics: `memory`, `discard`, `filesystem`, `postgres`, `gcs` or `s3`. | `filesystem` |
| `rawdata.limits.max-position-bytes` | `2000` | The longest [position](../glossary.md#position), in UTF-8 bytes. | `4000` |
| `rawdata.limits.max-publish-bytes` | `268435456` (256 MiB) | The most bytes one write to the store carries, at most `536870912` (512 MiB). It must hold the longest position and 32 bytes more. | `134217728` |

The keys of each rawdata-client provider are rawdata-client's, and the server gives it every key it has. The compose
setups use these:

| Provider | Keys in the compose setups |
|---|---|
| `filesystem` | `filesystem.storage-folder` (where the topics are kept), `local-temp-folder` (where writes are buffered before they are uploaded), `avro-file.max.seconds`, `avro-file.max.bytes`, `avro-file.sync.interval`, `listing.min-interval-seconds` |
| `postgres` | `postgres.driver.host`, `.port`, `.user`, `.password`, `.database` (the `rawdata.postgres.consumer.*` keys come from the [built-in defaults](#the-built-in-defaults)) |
| `gcs` | `gcs.bucket-name`, `gcs.service-account.key-file`, `gcs.listing.min-interval-seconds`, `local-temp-folder`, the `avro-file.*` keys |
| `s3` | `s3.bucket-name`, `s3.region`, `s3.prefix`, `s3.listing.min-interval-seconds`, `local-temp-folder`, the `avro-file.*` keys |

`local-temp-folder` must outlive the process, so it is a folder of a volume. The recovery of a topic writes through a
second store with the same keys, which the rawdata store gives `local-temp-folder` with `-recovery` after it.

### Encryption of content

The topics are encrypted when any key that starts with `data.collector.content.rawdata.encryption.` is set. Then the
content store is not made, and the server does not start, unless every part is right.
[Security](security.md#encryption-of-content) tells how to make the keys and change them.

| Key | Default | Meaning |
|---|---|---|
| `data.collector.content.rawdata.encryption.keys` | none | The names of the secrets that hold the content keys, newest first, separated by commas. The first encrypts; each decrypts what was written with it. A key is 32 bytes, or their Base64. |
| `data.collector.content.rawdata.encryption.secrets.provider` | none | The secret store the content keys are read from. |
| `data.collector.content.rawdata.encryption.secrets.*` | none | The secret store's own keys, with `data.collector.content.rawdata.encryption.` taken off, such as `data.collector.content.rawdata.encryption.secrets.mounted.directory`. |
| `data.collector.content.rawdata.encryption.safe.*` | none | The guarded memory of the content keys, such as `data.collector.content.rawdata.encryption.safe.memory.lock`. |

A [journey](../glossary.md#journey) that gives a login its session, or types a secret, runs only when
`data.collector.content.rawdata.encryption.keys` is set.

### Tasks

A task's settings (`limit`, `read-ahead`, `debug`, `previous`) are given on `PUT /tasks`
([REST API](rest-api.md#start-a-task)). The first three keys below are the defaults of the first three settings when a
task gives none, and the server checks them when it starts. `previous` has no default.

| Key | Default | Meaning | Example |
|---|---|---|---|
| `data.collector.task.limit` | none: no limit | The [entry limit](../glossary.md#entry-limit) of a task, a whole number from 1. The stream ends once the count reaches it. | `1000` |
| `data.collector.task.read-ahead` | `0` | How many positions a feed may have counted and not yet released before it asks for its next page, a whole number from 0. `0` asks for the next page once a page is complete. | `5` |
| `data.collector.task.debug` | `false` | `true` makes each task log every response it fetches: its status, its URL, the values with secret ones masked, and the body. | `true` |
| `data.collector.worker.threads` | the processors of the machine and 2 | The places of a task: the most items, entries or pieces of work it works on at once, and so the most of its requests in flight. `-1` is the default too. Another value under 1, or one that is not a number, makes `PUT /tasks` answer `500`. | `20` |
| `data.collector.worker.item-batch` | `0` | The items of a response that a query splits are started in batches of this many, each batch waited for before the next. `0` starts them without batches. | `100` |

[Start a task](rest-api.md#start-a-task) tells what the settings do to a run.

### Values a specification reads

| Key | Default | Meaning | Example |
|---|---|---|---|
| `data.collector.settings.<name>` | none | The value of `setting '<name>'` in a specification. A setting reads only keys that start with `data.collector.settings.`. A setting that is not set gives nothing, and a step that needs it fails. | `data.collector.settings.api.client-id=my-client` |

A setting is secret wherever it is used, so its value is masked in logs and answers. A password or a token is never a
setting: it is a `secret '<name>'`, read from a secret store ([Credentials and secrets](#credentials-and-secrets)).

### The HTTP client

These keys are read by each task, when it is made or when it starts.

| Key | Default | Meaning | Example |
|---|---|---|---|
| `data.collector.http.connect-timeout` | `PT20S` | How long a connection may take to open. Above zero. | `PT10S` |
| `data.collector.http.request-timeout` | `PT15S` | How long an attempt waits for its answer. A journey's steps have deadlines made from it too. | `PT1M` |
| `data.collector.http.attempts` | `3` | How many attempts a request has. | `5` |
| `data.collector.http.retry-wait` | `PT0.15S` | The wait after a failed attempt. | `PT0.5S` |
| `data.collector.http.retry-after.max` | `PT5M` | The longest wait a `Retry-After` of a `429`, a `503` or a status of `busy when status` may ask for. A longer one fails the request, except at a host with a budget: there the budget is held until that time, and the next attempt waits for units within `data.collector.limits.budget-wait`. A host is paused at most this long. | `PT1M` |
| `data.collector.http.backoff.first` | `PT1S` | The most a request waits after its first `429`, `503` or status of `busy when status` without `Retry-After`. The wait doubles after each one, with full jitter. | `PT2S` |
| `data.collector.http.backoff.max` | `PT1M` | The most a request waits after a `429`, `503` or status of `busy when status` without `Retry-After`. Not shorter than `backoff.first`. | `PT5M` |
| `data.collector.http.version` | `HTTP_2` | The HTTP version dc asks for: `HTTP_2` or `HTTP_1_1`, in any case. | `HTTP_1_1` |
| `data.collector.http.max-body-bytes` | `268435456` (256 MiB) | The most decoded bytes of a body dc holds or stores whole, from 1 to `2147483639`. A larger body fails with `response.too-large`. | `67108864` |
| `data.collector.http.max-stream-bytes` | `8589934592` (8 GiB) | The most decoded bytes of a body that an item stream is read from, in its file. | `1073741824` |
| `data.collector.http.user-agent` | none | A `User-Agent` that replaces dc's whole value. | `example-collector/1.0` |
| `data.collector.http.contact` | none | How to reach whoever runs dc: an `http` or `https` URL, or a `mailto:` address. dc's `User-Agent` becomes `data-collector/<version> (+<contact>)`. Checked at the start. | `mailto:ops@example.no` |
| `data.collector.http.accept-language` | none: no header | The `Accept-Language` dc sends, a list of language ranges. Checked at the start. | `nb-NO, nb;q=0.9, en;q=0.8` |
| `data.collector.secret-headers` | none | More header names whose values are masked in logs and manifests, separated by commas. `Authorization`, `Proxy-Authorization`, `Cookie`, `Set-Cookie` and names with `key`, `token`, `secret`, `signature` or `password`, in any case, are masked without it. | `X-Api-Ident` |
| `data.collector.http.host-mapping` | none | Sends the requests for an origin to another base URL: `origin=baseURL` pairs separated by `;`. The manifest and a failure keep the URL the specification asked for. For tests against a recorded source; the server logs a warning when it is set. | `https://data.brreg.no=http://localhost:9999/recorded/brreg` |

A header line of a source, a login or a request takes the place of the `User-Agent` and the `Accept-Language` above.
dc sends `Accept` from what reads the answer and never poses as a browser.

### Redirects and the address guard

dc follows each redirect itself and asks the [address guard](../glossary.md#address-guard) about every hop.
[Security](security.md#the-address-guard) tells what the guard refuses and why.

| Key | Default | Meaning | Example |
|---|---|---|---|
| `data.collector.http.redirects.max` | `10` | The most redirects a request follows. `0` follows none, and the redirect is the answer. | `5` |
| `data.collector.http.allowed-addresses` | none | The private addresses dc may reach for a host the text does not write: CIDRs, single addresses and host names, separated by commas or spaces. A host whose every address is in the list passes, and so does a host name in the list. | `10.20.0.0/16, intranet.example.no` |

### Limits per host

Every request of every task takes a place at its host's gate in the [host limiter](../glossary.md#host-limiter). The
text of a specification sets the caps of its hosts, and these keys are the operator's.
[Concepts](concepts.md#limits-per-host) tells how the limiter works as a user meets it.

| Key | Default | Meaning | Example |
|---|---|---|---|
| `data.collector.limits.block-cool-down` | `PT15M` | How long a [block](../glossary.md#block) fails the requests to its host. | `PT1H` |
| `data.collector.limits.wait-for-block` | `false` | `true` makes an attempt to a blocked host wait until the cool-down ends, in place of failing at once. A run's last block fails it whatever this says. | `true` |
| `data.collector.limits.blocks-per-run` | `2` | The blocks of a host a run meets that end its work on that host, 1 or more. | `1` |
| `data.collector.limits.budget-wait` | `PT1H` | The longest a request waits for the units of a host's [budget](../language/api.md#budgets-and-costs) to come free. One that would wait longer fails, and ends the run's work on that host. | `PT6H` |
| `data.collector.limits.forget` | `P7D` | How long after its last block the ceiling a block left rises again. Above zero. | `P1D` |
| `data.collector.limits.idle` | `PT10M` | How long a host that no run uses keeps its gate before it is dropped from memory. | `PT30M` |

### The store of host state

What the limiter learned of a host, and a block in force, are kept in the
[store of host state](../glossary.md#store-of-host-state), so they outlive a restart. These keys are read when the
server starts. [Operations](operations.md) tells how to run several servers on one store.

| Key | Default | Meaning | Example |
|---|---|---|---|
| `data.collector.limits.store` | `local` | The store: `local`, in the server's own LMDB under `data.collector.lmdb.directory` (in `_host-limits`), or the name of a store a plug-in gives, such as `postgres`. | `postgres` |
| `data.collector.limits.hosts-kept` | `10000` | The most hosts the store keeps. The one written longest ago is dropped first, never one whose budget instances share now. | `50000` |
| `data.collector.limits.egress` | none | The name of the network this server sends from, up to 100 letters, digits and `. _ : / -`. Servers that share a store and an egress share each host's budget. | `nat-gw-1` |
| `data.collector.limits.lease` | `PT10S` | How often a server renews its leases on a shared store, from `PT0.001S` to `PT1H`. A store that cannot be reached refuses calls for one lease. | `PT5S` |

Servers that share a store need clocks in step.

The store `postgres` is a plug-in that the image ships, and it is used only when `data.collector.limits.store` names
it ([Operations](operations.md#several-instances-postgres)). It keeps its tables in PostgreSQL 18 and reads these keys,
with `data.collector.limits.hosts-kept` and `data.collector.limits.lease` above. A key it requires that is missing,
or a value it refuses, stops the start:

| Key | Default | Meaning | Example |
|---|---|---|---|
| `data.collector.limits.postgres.host` | none (required) | The database server's host name or address. | `db.internal.example.no` |
| `data.collector.limits.postgres.port` | `5432` | Its port. | `5433` |
| `data.collector.limits.postgres.database` | none (required) | The database. | `dc` |
| `data.collector.limits.postgres.user` | none (required) | The user. | `dc` |
| `data.collector.limits.postgres.schema` | the user's search path | The schema of the tables, in lower case. | `dc_limits` |
| `data.collector.limits.postgres.ssl-mode` | `verify-full` | `verify-full` (the chain and the host name), `verify-ca` or `disable`. | `verify-ca` |
| `data.collector.limits.postgres.ssl-root-cert` | the JVM's trust store | The file of the certificates that sign the server's. | `/certs/db-ca.pem` |
| `data.collector.limits.postgres.timeout` | `PT5S` | How long a connection, and a statement on it, may take. Above zero. | `PT10S` |
| `data.collector.limits.postgres.password` | none: no password | The name of the secret that holds the password. It needs `data.collector.limits.postgres.secrets.provider`. | `limits-db-password` |
| `data.collector.limits.postgres.secrets.*` | none | The secret store of the password and its own keys, with `data.collector.limits.postgres.` taken off. | `data.collector.limits.postgres.secrets.provider=mounted` |
| `data.collector.limits.postgres.safe.*` | none | The guarded memory of the password. | `data.collector.limits.postgres.safe.memory.lock=preferred` |

### Crawls

These keys are read by each [crawl](../glossary.md#crawl) when it starts. [Crawling a site](crawling.md) tells how
they work in a crawl.

| Key | Default | Meaning | Example |
|---|---|---|---|
| `data.collector.crawl.max-pages` | `10000` | The most entries of a crawl whose text says none, and the most a text may say. | `50000` |
| `data.collector.crawl.max-crawl-delay` | `PT30S` | The longest `crawl-delay` of a `robots.txt` a crawl keeps to. A longer one fails the run. | `PT1M` |
| `data.collector.crawl.failures-in-a-row` | `10` | The entries in a row, in the frontier's order, that failed (no answer, a 5xx or a 429) at which the run fails. | `25` |
| `data.collector.crawl.robots-override-hosts` | none | The hosts on which a crawl's `robots allow` may apply, exact or `*.example.no`, separated by commas. One line here; [Security](security.md) and [Crawling a site](crawling.md#the-override-for-a-site-of-your-own) tell what it lifts. | `www.example.no, *.intern.example.no` |
| `data.collector.limits.crawl-default.at-once` | `2` | The most attempts at once at a host of a crawl's scope that the text declares no limits for. | `4` |
| `data.collector.limits.crawl-default.spacing` | `PT0.5S` | The least time between two starts at such a host. | `PT1S` |

### Connectors

These keys are read by each run of a connector, when it starts. A [connector](../glossary.md#connector) is a plug-in's
feature that walks one product, such as `sharepoint 1`. [Collecting with a connector](connectors.md#what-a-walk-stores)
tells what a walk stores, and [Checkpoints](connectors.md#checkpoints) how a later run reads them.

| Key | Default | Meaning | Example |
|---|---|---|---|
| `data.collector.walk.checkpoint-records` | `256` | The records of a walk's commits after which its state is written whole to the page topic, so a later run reads no further back. One is also written when the commits since the last wrote as much as the whole state, and at the end of each pass. A whole number from 1. | `1000` |
| `data.collector.walk.checkpoint-bytes` | `1048576` (1 MiB) | The most bytes of one record of such a checkpoint: a larger state takes more records. A whole number from 1. | `4194304` |
| `data.collector.connector.<name>.<key>` | none | A key of the connector `<name>`'s own. The connector asks for `<key>` alone and is given no other key. Its documentation names its keys; `sharepoint` has none. | `data.collector.connector.<name>.page-size=50` |

### The browser fetcher and Chromium

The fetcher `browser` reads these keys when a run first uses it. At least one of the two lists of endpoints is set.
[Operations](operations.md) tells how to run Lightpanda and Chromium beside dc, and
[Crawling a site](crawling.md#pages-made-by-scripts-the-browser) how a crawl uses the fetcher.

| Key | Default | Meaning | Example |
|---|---|---|---|
| `data.collector.browser.endpoints` | none | The DevTools endpoints of the Lightpanda browsers, each a `ws` or `wss` URL, separated by commas or spaces. | `ws://browser-1:9222/,ws://browser-2:9222/` |
| `data.collector.browser.slots-per-endpoint` | `5` | The pages each Lightpanda renders at once, 1 or more. Start Lightpanda with `--cdp-max-connections` of the same number. | `3` |
| `data.collector.browser.page-requests` | `100` | The most requests a page may make besides its document. `0` lets a page make none. | `50` |
| `data.collector.browser.chromium.endpoints` | none | The DevTools servers of the Chromium browsers that open a journey's session, each an `http` URL with a host and a port and nothing more, separated by commas or spaces. One session at a time each. | `http://chromium:9222` |
| `data.collector.browser.chromium.egress-proxy` | none: no session opens | The `http` URL of the egress proxy a session goes out through, as the browser reaches it. One line here; [Security](security.md#a-journeys-network) tells what the proxy must refuse. | `http://egress:3128` |
| `data.collector.journey.allowed-origins` | none: every journey in a browser is refused | The origins a journey's browser may open, the sites and their identity providers, separated by commas (not by spaces alone). A journey by requests does not read it. One line here; [Security](security.md#a-journeys-network) tells why. | `https://login.example.no,https://www.example.no` |

### Credentials and secrets

A `secret '<name>'` of a specification and a login's credentials are read with the secret store these keys name. Each
credential goes only where the operator binds it. One line each here; [Security](security.md) tells the rules, and
[Logins](logins.md) shows them in use.

| Key | Default | Meaning | Example |
|---|---|---|---|
| `data.collector.secrets.provider` | none: a run that reads a secret fails | The secret store of the runs' secrets ([Security](security.md#secret-stores)). | `mounted` |
| `data.collector.secrets.*` | none | The store's own keys, given to it with `data.collector.` taken off, such as `data.collector.secrets.mounted.directory` for `mounted`. | `data.collector.secrets.mounted.directory=/secrets/dc` |
| `data.collector.safe.*` | none | The guarded memory of the runs' secrets. | `data.collector.safe.memory.lock=preferred` |
| `data.collector.credentials.<name>.origins` | none: the secret is refused | The origins a `secret '<name>'` may go to, and the origins a signer's key `<name>` may sign for, separated by commas or spaces ([Security](security.md#secrets-in-a-specification)). | `data.collector.credentials.api.password.origins=https://api.example.no` |
| `data.collector.credentials.<name>.issuers` | none: the credential goes to no issuer | The issuers an `oauth` login's credential `<name>` (a key, a client secret, a refresh token or a certificate bundle) may go to, separated by commas or spaces ([Security](security.md#a-logins-credentials-and-their-issuers)). | `data.collector.credentials.client-certs.issuers=https://test.maskinporten.no/` |

`<name>` is the name the specification gives, and may hold dots. A run that names a secret with no binding is refused
before it sends anything.

### Client certificates

A specification that names a certificate bundle gets it from one of two places.
[Security](security.md#client-certificates) tells how to lay out each.

| Key | Default | Meaning | Example |
|---|---|---|---|
| `data.collector.certs.directory` | none | A folder whose subfolders are bundles, each with its `secret.properties`. Used when `data.collector.ssl-bundle.secrets.provider` is not set. The image does not set it. | `/certs` |
| `data.collector.ssl-bundle.secrets.provider` | none | The secret store that holds one bundle. When it is set, the folder is not read. | `google-secret-manager` |
| `data.collector.ssl-bundle.secrets.*` | none | The store's own keys, with `data.collector.ssl-bundle.` taken off. | `data.collector.ssl-bundle.secrets.project-id=my-project` |
| `data.collector.ssl-bundle.safe.*` | none | The guarded memory of the bundle. | `data.collector.ssl-bundle.safe.memory.lock=preferred` |
| `data.collector.ssl-bundle.name` | none | The name of the bundle, as the specification names it. | `client-certs` |
| `data.collector.ssl-bundle.public-certificate`, `.private-certificate` | none | The names of the secrets that hold the certificate and its key, in PEM. | `client-cert` |
| `data.collector.ssl-bundle.passphrase` | none | The name of the secret that holds the passphrase of an encrypted key. | `client-certs-passphrase` |
| `data.collector.ssl-bundle.trust-certificates` | none: the JVM's trust store | The name of the secret that holds the CA certificates of the servers, in PEM. Once set, the secret must be there. | `client-certs-ca` |

A specification that names a bundle when neither `data.collector.certs.directory` nor
`data.collector.ssl-bundle.secrets.provider` is set is refused.

### The server's databases, the integrity check, recovery and the dump

[Operations](operations.md) tells how to run an integrity check and a recovery.

| Key | Default | Meaning | Example |
|---|---|---|---|
| `data.collector.lmdb.directory` | `/var/lib/dc/lmdb` in the image; `lmdb` in the working directory outside it | The folder of the server's LMDB databases: the topics' indexes and the local store of host state. A path that starts with `.` is under the working directory, with `lmdb` added. | `/data/lmdb` |
| `data.collector.lmdb.max-bytes` | `52428800` (50 MiB) | The most bytes each of those databases may grow to, at least `1048576` (1 MiB). | `209715200` |
| `data.collector.integrity-check.timeout` | `PT15S` | How long the check waits for the next message of a topic before it ends. | `PT1M` |
| `data.collector.dump.enabled` | `false` | `true` writes the messages of one topic to files as they are stored. Any value but `true`, in any case, is `false`. | `true` |
| `data.collector.dump.topic` | none | The topic to write to files. Without a valid topic name nothing is written, and a warning is logged. | `demo-site` |
| `data.collector.dump.directory` | `/var/lib/dc/storage` in the image; none outside it | The folder the files go to, one folder for the topic. Empty is `storage` in the working directory. When it is not set, nothing is written, and a warning is logged. | `/rawdata/files` |

## When a value is wrong

A wrong value is found in one of three places. A message names the key and what it takes, and does not show the
value, with the exceptions in the last paragraphs of [At the start](#at-the-start) and
[When a task starts](#when-a-task-starts).

### At the start

The server checks these when it starts, and does not start with a wrong one: the server's token and its secret store,
`data.collector.server.port`, `data.collector.server.max-body-bytes`, `data.collector.worker.stop-timeout`,
`data.collector.integrity-check.timeout`, the three task defaults, `data.collector.http.contact`,
`data.collector.http.accept-language`, the plug-ins' folder, the content store and its encryption, the store of host
state with `data.collector.limits.forget`, `.egress`, `.lease` and `.hosts-kept` (and `data.collector.lmdb.max-bytes`
for the store `local`, or the keys of `postgres`), and the CORS keys when CORS is on. The JVM then ends with exit
code 1. The message is the last `Caused by` of the log:

```console
$ docker run --rm --name dc-config -v "$PWD/secrets:/dc-secrets:ro" --env-file token.env \
    -e DC_data.collector.task.limit=abc data-collector:dev
...
Caused by: java.lang.IllegalArgumentException: The configuration key data.collector.task.limit takes a whole
  number from 1
```

A file in `/conf` is checked the same way. With `data.collector.http.contact=ops@example.no` in
`/conf/application.properties`, which has no `mailto:`:

```
Caused by: java.lang.IllegalArgumentException: data.collector.http.contact is not an http or https URL or
  a mailto: address, without spaces, parentheses or a backslash
```

A store of host state the server does not have stops the start too. The image has `local` and `postgres`:

```console
$ docker run --rm --name dc-config -v "$PWD/secrets:/dc-secrets:ro" --env-file token.env \
    -e DC_data.collector.limits.store=redis data-collector:dev
...
Exception in thread "main" java.lang.IllegalArgumentException: data.collector.limits.store names no store of
  host state this server has; it has local and postgres
```

Not finished: two keys checked at the start show a wrong value and do not name the key. A value of
`data.collector.server.port` that is not a whole number fails with `NumberFormatException: For input string: "..."`.
A regular expression in `data.collector.server.cors.allow.origin` that does not compile fails with a
`PatternSyntaxException`, whose message quotes the expression.

### When a task is made

Some keys are read when `PUT /tasks` makes a task: `data.collector.http.allowed-addresses`,
`data.collector.credentials.<name>.origins`, `data.collector.http.version`, `data.collector.http.host-mapping`,
`data.collector.http.connect-timeout`, `data.collector.worker.threads`, and the client certificates
(`data.collector.certs.directory` or the `data.collector.ssl-bundle.*` keys). A wrong value makes `PUT /tasks`
answer `500` with no body, and the log names the key. In these runs `brreg.dc` is the example
`collectors/brreg/specs/enhetsregisteret-test-spec.dc`. With `DC_data.collector.http.allowed-addresses=10.0.0.0/33`:

```console
$ curl -s -X PUT -H "Authorization: Bearer $(cat secrets/bearer-token)" --data-binary @brreg.dc \
    'http://127.0.0.1:19936/tasks?limit=5' -w '\n%{http_code}\n'

500
```

```
ERROR request - UT005071: Undertow request failed HttpServerExchange{ PUT /tasks}
java.lang.IllegalArgumentException: data.collector.http.allowed-addresses: entry 1 is not a CIDR, an address
  or a host name
```

### When a task starts

The other keys of a task are read when its run starts: the HTTP client's request timeout, attempts, back-off and body
limits, the headers dc adds, the redirects, the limiter's keys, the crawl's keys, the walk's keys, a journey's origins
and the browser's keys. Then `PUT /tasks` answers `201`, and the task fails at once. The log says why. With
`DC_data.collector.http.redirects.max=-1`:

```console
$ T=$(cat secrets/bearer-token)
$ curl -s -X PUT -H "Authorization: Bearer $T" --data-binary @brreg.dc 'http://127.0.0.1:19936/tasks?limit=5' \
    -w '\n%{http_code}\n'

201
```

```
ERROR WorkerService - Completed worker: [FAILED] 01a26d10-c46f-7e9e-99a7-5a37df605de5
ERROR WorkManager - Worker failed: java.util.concurrent.CompletionException:
  java.lang.IllegalArgumentException: data.collector.http.redirects.max is under 0
```

Not finished: a wrong value of a key that is read when a task is made or starts does not stop the server's start, so
it is found only by the first task. Check a new configuration with a short task, such as one with `limit=1`.

Not finished: a few keys show a wrong value in the log and do not name the key. A value that is not a whole number of
`data.collector.http.attempts`, `data.collector.http.redirects.max`, `data.collector.worker.threads`,
`data.collector.worker.item-batch` or `data.collector.limits.blocks-per-run` fails with
`NumberFormatException: For input string: "..."`, and so does a value that is set and empty. A value of
`data.collector.http.version` that is not a version fails with `No enum constant ...` and the value. A wrong
`rawdata.limits.max-position-bytes` or `rawdata.limits.max-publish-bytes` is shown in the message that names it. With
`DC_data.collector.http.attempts=three`:

```
ERROR WorkManager - Worker failed: java.util.concurrent.CompletionException:
  java.lang.NumberFormatException: For input string: "three"
```

### A key that is spelled wrong

The server takes every key it is given and reads only those it knows. A key that is spelled wrong, or a variable
written in upper case, gives no message and leaves the default in place.
[See which keys the server has](#see-which-keys-the-server-has) shows how to find it.
