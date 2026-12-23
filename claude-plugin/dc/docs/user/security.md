---
title: "Security"
description: >-
  What dc protects and what the operator sets: the token, secrets, credentials, the address guard, encryption.
order: 11
---

# Security

This page describes what Data Collector (dc) protects and what the operator of a deployment configures for it. It is
the reference for the origins and issuers that credentials and secrets may be sent to, the address guard, encryption at
rest of what dc stores, and client certificates. It is for people who run dc and are responsible for a deployment.
[Configuration](configuration.md) lists each key's default, and [Logins](logins.md) how a specification declares a
login.

## What dc protects

dc reads from sources with credentials an operator provides, and stores what it reads. dc enforces these rules itself,
regardless of what a [specification](../glossary.md#specification) declares:

- Only a client with the server's token can use the server.
- A secret is never a value of dc's configuration. dc reads it from a secret store when it needs it.
- A credential is sent only to the origins or the [issuers](../glossary.md#issuer) the operator binds it to. A
  specification that names a credential with no binding is refused before anything is sent.
- A connector, which is code of a plug-in, never holds a credential. dc applies its logins, and its requests are sent
  only where those logins may be sent.
- dc connects to no metadata address unless the operator allows it, and to no loopback, private, link-local or shared
  address unless the specification writes that host or the operator allows the address.
- No secret and no configuration value appears in a log, an exception message, `/health`, a manifest or the response
  of a [dry run](../glossary.md#dry-run).
- What dc stores can be encrypted, and once encryption is configured nothing is written in clear text.

An [origin](../glossary.md#origin) is the scheme, host and port of a URL. `https://api.example.com/v1` and
`https://api.example.com:443/v2` are one origin. `http://api.example.com` and `https://files.example.com` are two
others. A binding names origins in that form, such as `https://api.example.com:8443`, with no path.

The responses on this page come from the image built from the repository, or from the stack with the Acme stand-in
([How the examples were run](getting-started.md#how-the-examples-were-run)). A log line is shown without its time and
thread.

## The server's token

Every endpoint of the server requires the [server's token](../glossary.md#servers-token), including `/ping`, `/health`
and `/metrics`. A request whose `Authorization` header is `Bearer` and the token is accepted. Any other request gets
`401 Unauthorized` with `WWW-Authenticate: Bearer realm="data-collector"`.

The bearer token is a secret, so the configuration only names it, and the server reads it at startup from a secret
store ([Secret stores](#secret-stores)). `data.collector.server.authentication.bearer.secret` names the secret, and the
keys under `data.collector.server.authentication.secrets.` configure the store
([The server's token](configuration.md#the-servers-token-datacollectorserverauthentication) lists them all).

The server keeps only the SHA-256 digest of the token, computed in guarded memory, and closes the secret immediately. A
request's token is compared by its digest, in constant time. One trailing line break after the token, which a file often
ends with, is ignored. The server does not start when no secret is named, when the store or the secret is not found, or
when the token is shorter than 32 bytes. The error message names the key and the secret, never the token. Without a
token the image exits immediately:

```text
Exception in thread "main" java.lang.IllegalStateException: data.collector.server.authentication.bearer.secret is not set: every endpoint requires authentication with a token the secrets client reads
```

With a folder of secret files, as a Kubernetes or Docker secret or a bind mount provides it, generate a token once and
mount the folder into the server. The container's user, 10001, must be able to read the file:

```sh
mkdir -p dc-secrets && openssl rand -hex 32 > dc-secrets/bearer-token
chmod 755 dc-secrets && chmod 644 dc-secrets/bearer-token
docker run -d --name dc -p 127.0.0.1:9990:9990 -v "$PWD/dc-secrets:/dc-secrets:ro" \
  -e DC_data.collector.server.authentication.secrets.provider=mounted \
  -e DC_data.collector.server.authentication.secrets.mounted.directory=/dc-secrets \
  -e DC_data.collector.server.authentication.bearer.secret=bearer-token \
  data-collector:dev
```

A client sends the file's content:

```console
$ curl -si http://127.0.0.1:9990/ping
HTTP/1.1 401 Unauthorized
WWW-Authenticate: Bearer realm="data-collector"
Content-Length: 0

$ curl -si -H "Authorization: Bearer $(cat dc-secrets/bearer-token)" \
    http://127.0.0.1:9990/ping
HTTP/1.1 200 OK
Content-Length: 0
```

To rotate the token, write the new one to the secret and restart the server. It reads the token at startup only.

## CORS and JMX

CORS is off. A browser on another origin cannot read the server's responses until
`data.collector.server.cors.allow.origin` lists regular expressions that match its `Origin` in full
([CORS](configuration.md#cors-datacollectorservercorsallow)). A preflight (`OPTIONS` with an `Origin`) from an allowed
origin, for an allowed method and allowed headers, gets `204` without the token. Every other request still requires the
token.

JMX is off in every image. Only the debug image has the Java modules that remote JMX needs, and only JVM options the
operator sets turn it on. Remote JMX without a password lets anyone who can connect to its port control the JVM, so
publish that port on the machine's loopback address only
([Diagnostics with the debug image](operations.md#diagnostics-with-the-debug-image)).

## Secret stores

dc reads every secret with the secrets client, which keeps a secret's value, and the credentials for a store, in guarded
native memory outside the Java heap. A secret store is selected by a provider name. The image has four:

| Provider | Where the secrets are | What the process needs |
|---|---|---|
| `mounted` | Files the platform mounts in a folder (`secrets.mounted.directory`), a secret's name being its path there. Read-only. | Nothing. |
| `google-secret-manager` | Google Secret Manager (`secrets.project-id`, `secrets.credentials`). | The metadata server on Google Cloud, or for development the login of `gcloud`. No key file. |
| `aws-secrets-manager` | AWS Secrets Manager (`secrets.region`, `secrets.credentials`). | The role of an ECS task, EKS Pod Identity, an EC2 instance, or a shared credentials file. |
| `safe-configuration` | A local file of `key=value` lines (`secrets.property-resource-path`), for development and tests. | Nothing. |

The [secrets client](https://github.com/descoped/secrets-client-project) documents the keys of each provider. On Google
Cloud, `secrets.credentials=metadata` uses the metadata server. On AWS, `container`, `instance` or `profile` selects the
credentials, and keys in environment variables are read only with `environment`. Where the platform mounts secrets as
files, `mounted` is the most secure choice: the process holds no credential and has no network code for its secrets.

dc opens a secret store in five places, each with its own keys. Every key under a prefix is passed to the store with the
part before `secrets.` or `safe.` removed, so `data.collector.content.rawdata.encryption.secrets.region` is the store's
`secrets.region`:

| What is read | The store's keys | Its guarded memory |
|---|---|---|
| Server's token | `data.collector.server.authentication.secrets.*` | `data.collector.server.authentication.safe.*` |
| Specifications' secrets | `data.collector.secrets.*` | `data.collector.safe.*` |
| Content keys | `data.collector.content.rawdata.encryption.secrets.*` | `data.collector.content.rawdata.encryption.safe.*` |
| Certificate bundle | `data.collector.ssl-bundle.secrets.*` | `data.collector.ssl-bundle.safe.*` |
| Host state password | `data.collector.limits.postgres.secrets.*` | `data.collector.limits.postgres.safe.*` |

The specifications' secrets are each `secret '...'`, a login's client key, client secret and refresh token, a signer's
key and a secret a journey types. Without `data.collector.secrets.provider`, a specification that reads a secret fails
when it reads it, with "A secret cannot be read: the worker has no secrets provider". The store is opened at a run's
first read and closed when the run ends.

`mounted` returns a secret exactly as the file contains it, including a PEM key with its line breaks.
`safe-configuration` stores each secret on one line, so a key there is a JWK or a PEM on one line. A private key that a
login's `client key` or a signer's `key` names is a JWK or PKCS#8, in PEM (`-----BEGIN PRIVATE KEY-----`) or DER.
Convert a key in the older `RSA PRIVATE KEY` or `EC PRIVATE KEY` form to PKCS#8 once:
`openssl pkcs8 -topk8 -nocrypt -in old.pem -out key.pem`.

Never pass a secret to the server in an environment variable or a dc configuration file. The JVM keeps both as text on
its heap, and the plug-ins' content stores, fetchers and host state stores receive the whole configuration.

Not finished: the provider `postgres` of the rawdata client, which stores content in PostgreSQL, reads its password from
the configuration key `postgres.driver.password`. A deployment that stores content in PostgreSQL sets that password as a
configuration value until the provider reads it from a secret store.

## Secrets in guarded memory

A secret is read into memory outside the Java heap, which the secrets client locks so that it is never swapped to disk.
dc uses it there and closes it, which wipes it. A request's text that contains a secret is copied to the heap as
late as possible, and wiped once the request is sent, where dc owns the copy.
[Architecture](https://github.com/descoped/data-collector-project/blob/master/docs/developer/architecture.md) lists where each secret is on the heap.

The platform must meet three requirements. The server needs native access, which the image grants `java`. A secret store
accessed over the network needs OpenSSL 3, which every image has. The process must be allowed to lock a little memory.

A container whose locked-memory limit is too small fails with `Cannot lock`. Raise the limit
(`docker run --ulimit memlock=8388608`, or `ulimits: memlock:` in a compose file, as the stack's setup `encrypted`
does). Or set `safe.memory.lock=preferred` under the prefix of the store's guarded memory, such as
`data.collector.safe.memory.lock=preferred`, which falls back to unlocked memory when it must. That memory may be
swapped.

## Secrets in a specification

A specification reads a [secret](../glossary.md#secret) with `secret 'name'`: as the default of a parameter, in a
header, a URL or a body, or as an argument of a function or a signer
([Values](../language/core.md#values)). This specification sends the Acme API an API key in a header:

```dc
specification AcmeKeyedOrders "The Acme orders, asked for with a key" {
  uses api 1, jq 1
  topic "acme-keyed-orders"
  parameter apiKey = secret 'acme-api-key'

  source "https://api.example.com" {
    header accept = "application/json"
    header X-Api-Key = "${apiKey}"
  }

  feed orders "/orders?page=${page}" {
    start page = 1
    items jq '.orders[]' key jq '.id' {
      store order
    }
    next page = jq '.nextPage'
  }
}
```

The operator binds each such secret to the origins of the requests it may be sent in:

```properties
data.collector.credentials.acme-api-key.origins=https://api.example.com
```

`data.collector.credentials.<name>.origins` lists origins separated by commas or spaces. An entry that is not an
origin (an `http` or `https` URL with a host, an optional port, and nothing more) fails each task when it is created,
and the error message names the key, never its value. dc enforces a secret's binding in two steps:

- **Before the run sends anything**, every `secret '...'` of the specification must be bound to origins. A secret
  bound to no origin refuses the run, with a message that names the secret and its location in the specification. On a
  server whose secret store contained the secret, with no binding, the run failed with:

  ```text
  The secret 'acme-api-key' in parameters[apiKey] is bound to no origin: the operator binds a secret to the origins of the requests it may go into with data.collector.credentials.acme-api-key.origins
  ```

- **Before each request is sent**, every secret the request reads, directly, through a name or through the argument
  of a call, must be bound to the request's origin. A request to another origin fails before it is sent, and the
  message names the secret and the origin, never a value. With the secret bound to `https://api.example.org` only:

  ```text
  The secret acme-api-key may not go to https://api.example.com
  ```

A login's own requests, and the headers a login returns, are validated the same way.

A secret stays secret wherever it is used. A parameter whose default reads a secret, and a header or an argument that
reads one, is secret regardless of its name. A secret is never part of what dc stores, a
[page mark](../glossary.md#page-mark), a query, a topic's name or the source's URL. A task whose topic reads a secret is
refused with `400`, and a run that reaches a source's URL or a query's binding that reads one fails there, naming the
location. A dry run shows `****` in place of a secret and reads no secret.

Not finished: `POST /specifications/validate` and the image's check of specification files do not report a secret in a
topic, the source's URL or a query's binding. They report such a specification as valid, and the task or its run is
refused as above.

A name bound only to issuers ([below](#a-logins-credentials-and-their-issuers)) is a login's credential, and
`secret 'name'` cannot read it.

## A login's credentials and their issuers

An `oauth` [login](../glossary.md#login) authenticates to its issuer with a credential the specification names: a
certificate bundle (`client certificate "bundle"`, `client tls "bundle"`), a private key (`client key "name"`), a client
secret (`client secret "name"`) or a refresh token (`grant refresh token "name"`). The key, the client secret and the
refresh token are read from the specification's secret store. The operator binds each credential, by its name, to the
issuers it may be sent to ([credential binding](../glossary.md#credential-binding)):

```properties
data.collector.credentials.acme-client.issuers=https://login.example.com
data.collector.credentials.acme-signing-key.issuers=https://login.example.com/tenant
```

`data.collector.credentials.<name>.issuers` lists issuers separated by commas or spaces, each written exactly as the
login writes it. At the start of a run, before anything is sent, the credential of every `oauth` login the specification
declares must be bound to its issuer, whether a request uses the login or not. A login whose issuer is not listed for
its credential fails the run, and the message names the login and the credential, never the issuer. So a specification
cannot send a bundle, a key or a secret to an issuer the operator did not name.

What is sent where:

- The grant and the client authentication are sent only to the `https` token endpoint that the issuer's own metadata
  names.
- A client secret is sent only as `Authorization: Basic` to that token endpoint, never in a form, to the metadata
  endpoint or to the source.
- A private key is read into guarded memory when it signs, and closed when the signature is computed.
- The session the login obtains, its `Authorization` header and DPoP proofs, is sent only to the origin of the source's
  URL and the origins the login lists with `for`. A request with the login to any other origin fails before it is sent.
- The key of `bind dpop` is generated for the run and exists in memory only. A proof is never logged or shown.
- dc's own requests for an `oauth` login, to the issuer's metadata and its token endpoint, follow no redirect.

A refresh token that the issuer rotates is written back to the secret store as a new version, as soon as the issuer's
response is read and before the new access token is used. A failed write fails the run. So a login with a refresh token
needs a writable store (`safe-configuration`, `google-secret-manager`, `aws-secrets-manager`, with permission to add a
version). `mounted` is read-only, so dc refuses it. To prove that the store can write, dc writes the version it holds
back once for each store and name during the server's lifetime, at the first run that holds the token.

A rotating refresh token is used by one run at a time, because an issuer that receives a used refresh token again may
revoke the grant. A task whose refresh token another running task of the server uses is refused before it sends
anything. Servers that share a [host state store](../glossary.md#host-state-store) renew the token under a lock in that
store, which contains a hash of the token's name and nothing of the token. The refresh token that an interactive login
through a journey obtains is held in guarded memory for the run, and never written to a store.

A login by requests, which posts a password or a key to a source, reads it with `secret '...'`, and that secret is
bound to origins as [above](#secrets-in-a-specification).

## A signer's key

A [signer](../glossary.md#signer) adds the headers that sign a request, and is a [plug-in](../glossary.md#plug-in) of
the deployment. A signer argument of the type `key` names a private key in the specification's secret store. The signer
receives a handle that signs with the key, never the key itself. The key's `.origins` binds it to the origins of the
requests it may sign:

```properties
data.collector.credentials.acme-signing-key.origins=https://api.example.com
```

A key bound to no origin, or only to issuers, refuses the run before anything is sent. A request to another origin fails
before it is signed, with "The key name may not sign a request to https://host". So a specification cannot make a stored
key sign for an origin it chooses. [api 1](../language/api.md) lists a signer's keywords.

## A connector's logins and requests

A [connector](../glossary.md#connector) is a plug-in's feature that walks one product. Its code runs in the server, and
dc gives it no credential. The connector asks dc to send each request, and dc adds the login, sends the request through
the [address guard](#the-address-guard), its host's limits and its redirects, and returns the response to the connector.
dc enforces these rules on every connector, regardless of what its code does:

- **No secret in its block.** No value of the connector's block reads a `secret '...'`, directly or through a parameter
  (`connector.secret`). A value reads a `setting '...'` or calls a function only in a slot the connector keeps hidden
  (`connector.hidden-value`), and its result is masked wherever it is shown.
- **Its logins.** The block's `auth` line names the login of its requests. A keyword of the connector may name a second
  login, which must list its origins with `for` (`connector.login-origins`), and its session is sent to those origins
  only. A `401` renews the login of that request only.
- **Request origins.** A request with the block's login is sent to the source's origin or to an origin the login lists.
  A request with a second login is sent only to an origin that login lists. Any other URL (`connector.origin`), or a
  login the block does not name (`connector.login`), stops the walk and fails the run before the request is sent.
- **No credential in a header.** A request fails the run before it is sent (`connector.header`) when it has a header
  that is secret by its name ([below](#redaction-in-logs-and-responses)), such as `Authorization` or `X-Api-Key`. So
  does a header that dc or the HTTP client sets: `Host`, `Connection`, `Content-Length`, `Content-Type`, `Expect`,
  `Upgrade`, `Transfer-Encoding`, `TE` and `Trailer`.
- **No cookies.** The cookies a source sets are not stored and not passed to the connector.
- **Its own configuration only.** A connector reads only the keys under `data.collector.connector.<name>.`.

Each `oauth` login the specification declares needs its credential bound to its issuer, so declare a login only when a
line uses it. [The connector's logins](connectors.md#the-connectors-logins) describes how a specification names them.

## Credential scope

In addition to the operator's bindings, each credential of a specification is sent only where it belongs:

| What | Sent to |
|---|---|
| Source's headers and signer | Requests to the origin of the source's URL. |
| Login's session and headers | Requests that name the login, to the source's origin or one the login lists with `for`. |
| Login's cookies | As the session, and only where the cookie's own `Domain`, `Path` and `Secure` allow too. |
| Request's own headers | That request; a header that reads a secret only to an origin the secret is bound to. |
| `secret '...'` | Requests to the origins its `.origins` lists. |
| Signer's key | Signs requests to the origins its `.origins` lists. |
| Login's grant and proof | The issuer's `https` token endpoint, for an issuer its `.issuers` lists. |
| Fetcher's request | Its own headers and options only; a login, a signer or a secret header is refused (`fetch.credentials`). |
| Headers dc adds | Every request that does not set them: `User-Agent`, `Accept`, `Accept-Encoding`, `Accept-Language`. |

A login a connector names in a slot is sent only to the origins it lists. A fetcher here is a plug-in's fetcher, named
with `fetch with`, and a request to a source that signs is also refused through it.

A bundle's client certificate is not bound to an origin. Java's HTTP client offers it to any server that requests one in
a TLS handshake. It is not a secret: its private key never leaves dc, and a server that receives the certificate learns
dc's identity and nothing it could sign with.

## Redirects and credentials

dc follows each [redirect](../glossary.md#redirect) itself (301, 302, 303, 307, 308), one hop at a time and at most
`data.collector.http.redirects.max` hops for a request. It never follows a redirect from `https` to `http`, a redirect
loop, or one hop past the maximum. Each hop passes [the address guard](#the-address-guard) and carries only what may be
sent to its origin, which prevents credential leakage on a cross-origin redirect:

- The source's headers and the signer are applied only to the request's own origin. The signer signs each hop again.
- A login's session is sent only to the login's origins, and only when every secret it read may be sent there.
- A request's own header is sent to another origin only when it is allowed there. A header that is secret by its name,
  or contains a setting or a call, is sent only to the request's own origin. A header that reads a secret is sent only
  to origins the secret is bound to.

What a hop omits is logged at `INFO` by its name and the hop's origin, never a value. A body or a URL cannot be omitted,
so a redirect fails the request before the hop is sent (`redirect.secret`) when:

- a 307 or 308 keeps a body that reads a secret not bound to the hop's origin;
- the hop repeats the request's path and query, which read a secret not bound to the hop's origin;
- the request goes through a fetcher whose options read a secret not bound to the hop's origin.

A redirect to another origin than the request's is stored and shown as its origin only, such as
`https://files.example.com/****`: in the [manifest](../glossary.md#manifest)'s `final-url`, the logs, a failure and
`/health`. A pre-signed download puts a signature in the URL it redirects to, and anyone who has that URL can download
the file while the signature is valid. A redirect to the request's own origin is kept unchanged.

A crawl stores the full final URL, because that URL is the document's identity, a crawl follows a redirect only within
its scope, and a recrawl reads the URL back. When the page a journey's browser ends on is at another origin than the
journey's, the journey stores only its origin. [api 1](../language/api.md) describes the redirect rules for authors of
specifications.

## The address guard

The address guard prevents server-side request forgery (SSRF). Before each hop of every request is sent, including the
first, dc resolves the host and checks its addresses ([address guard](../glossary.md#address-guard)). A host that the
specification does not write is refused when one of its addresses is one of these:

| Kind | Addresses |
|---|---|
| loopback | `127.0.0.0/8`, `::1` |
| link-local | `169.254.0.0/16`, `fe80::/10` |
| private | `10.0.0.0/8`, `172.16.0.0/12`, `192.168.0.0/16`, `fc00::/7` |
| shared | `100.64.0.0/10` |
| unspecified | `0.0.0.0/8`, `::` |
| multicast or broadcast | `224.0.0.0/4`, `ff00::/8`, `255.255.255.255` |
| cloud metadata | `169.254.169.254`, `fd00:ec2::254`, `fd20:ce::254`, `fd00:c1::a9fe:a9fe`, `100.100.100.200`, and `metadata.google.internal` by its name |

A host the specification does not write is one that a value, a setting or a call fills in, such as a link in a source's
response, or one a redirect leads to. An IPv4 address embedded in an IPv6 one (`::ffff:10.0.0.1`, or behind the NAT64
prefix `64:ff9b::/96`) is treated as the IPv4 address. The refusal (`address.refused`) names the origin and the kind of
address, never an address the name resolved to, and the request is not retried. A run whose source linked to
`http://10.0.0.5/doc/1` failed with:

```text
address.refused: http://10.0.0.5 is a private address, which dc does not reach unless the operator allows it (data.collector.http.allowed-addresses)
```

A host the specification does not write whose name cannot be resolved is also refused (`address.unresolved`), because
its addresses cannot be checked. That fails the attempt, and a later attempt may succeed.

**A host the specification writes** is the author's choice and passes, so a deployment's own private service that a
specification names needs no entry. These are written hosts: the host of the source's URL, of a `limits for` block,
of an origin a login lists, of an `oauth` login's issuer, of a crawl's URL and its scope, and of a request's URL whose
scheme and host come before its first `${`. `https://api.example.com/v1/${id}` writes `api.example.com`; `${link}`
and `https://${host}/v1` write none.

**A metadata service** is refused for a written host too, by its name, its address and what its name resolves to. For a
written host that a plug-in's [fetcher](../glossary.md#fetcher) fetches, dc detects a metadata service only by its name
and by an address in the URL, because dc does not connect to it.

**A numeric host** that is not an IPv4 address in its one canonical form (four decimal parts from 0 to 255, without a
leading zero) is refused on every request, including a written one. `2852039166`, `169.254.43518`,
`0xa9.0xfe.0xa9.0xfe` and `0251.0376.0251.0376` are each `169.254.169.254` to a browser or the C library, which a
plug-in's fetcher may use.

**An `oauth` login's token endpoint** comes from the issuer's metadata, not from the specification. On a host other than
the issuer's, the token endpoint is subject to the whole guard, so an issuer inside the deployment's network needs its
address in the allow list.

**The allow list.** `data.collector.http.allowed-addresses` lets a deployment's private services be reached through a
host the specification does not write, or through a redirect. It lists blocks (`10.20.0.0/16`), single addresses and
host names, separated by commas or spaces, and is empty by default. A host whose every address is in a listed block
passes, and so does a host listed by its name. Either also allows a metadata service, so never list a block or a name
that includes one. An invalid entry fails each task when it is created, and the message names the key and the entry's
number.

**The host mapping.** An origin that `data.collector.http.host-mapping` maps to another address passes the guard: dc
never connects to the addresses of its name, and the mapping's target is the operator's choice.

**What the guard does not prevent.** dc checks the addresses its resolver returns before a hop is sent, and Java's HTTP
client resolves the name again when it connects. A name whose DNS response changes between the two (DNS rebinding) can
direct a request to an address the guard would refuse. Where that matters, run dc behind an egress firewall or a network
policy that blocks the private and metadata ranges, which also covers what a plug-in's fetcher sends. A crawl's browser
connects only to the page's origin or where the guard allows
([Crawling a site](crawling.md#script-rendered-pages-the-browser)).

## Redaction in logs and responses

dc keeps secrets out of its logs, its exception messages, `/health`, the manifests it stores with each message, and the
response of a dry run:

- **Secret headers** keep their names, and their values are masked as `****`. A header is secret when it is
  `Authorization`, `Proxy-Authorization`, `Cookie` or `Set-Cookie`, when its name contains `key`, `token`, `secret`,
  `signature` or `password` in any case, when `data.collector.secret-headers` names it, when a login returns it, or when
  a signer adds it.
- **URLs** in logs and messages keep the scheme, host, path and the names of query parameters. Query values and user
  information are masked as `****`, and the fragment is omitted. What a secret, a setting or a call wrote into a URL,
  including its path, is `****` there. A manifest keeps the URL as it was sent, with `****` for what reads a secret.
- **Bodies and documents** are reported by their length and content type, never their content. The body of an error
  response is logged at `DEBUG` only ([Logs](operations.md#logs)). A token endpoint's error body can echo the
  credentials it was sent, so keep the level at `INFO` where the log must not contain them.
- **A failed query** reports the class of the parser's exception and its line and column, never the parser's message,
  which can quote the document.
- **A token endpoint's error** is logged at `WARN` with its status, its `error` and its `error_description`, with
  every value the token request sent masked in the description. The run's failure contains only the status and the
  code.
- **A login** keeps its `next` values private, and the headers it returns are secret headers.
- **A signer's** arguments and the names they read are secret everywhere. A signer that fails is reported by its name
  and the class of its exception.
- **A value that fails** is reported by its field and its name, setting or function. A value a task sets for a
  parameter (`PUT /tasks?name=value`) is not logged.
- **The configuration**: `/health?config` lists every key with the value `****`
  ([See which keys the server has](configuration.md#see-which-keys-the-server-has)).
- **A dry run** reads no `setting '...'` and no secret, runs no login and calls no signer. It shows each secret header
  as `****`, and in a request's URL each secret name, setting and call as `****`. It logs none of its body.

The exceptions are the headers the operator sets for every host, the `User-Agent` with its contact and
`Accept-Language`, and the task setting `debug`. A task with `debug=true` logs each response of its request functions
and feeds at `INFO`: its status, its URL masked, the run's values with the secret ones masked, and the whole body. A
source's documents may contain personal data or their own tokens, so set `debug` only where the log may contain them.
The specification of [Secrets in a specification](#secrets-in-a-specification), run with `debug=true`, logged this
for its first page, the body cut here after its first order's status:

```text
INFO  Functions -
State:
    URL [200]: https://api.example.com/orders?page=****
    Variables: apiKey=****, page=1
    Body: {
  "orders": [
    {
      "id": "A-1001",
      "status": "paid",
```
The [REST API](rest-api.md#topics) returns a topic's content to anyone who has the server's token: the positions, and
each content's bytes, always as a download, so that a source's HTML never runs as a page of the server. The content of
an encrypted content store is refused unless `data.collector.content.browse.encrypted=true`. The server logs none of
it, nor the source of a stored specification or an API document.

A [probe](rest-api.md#fetch-one-response) returns one response of a source, at most 1 MiB of it, to anyone who has the
server's token. It sends its one request as a task does: each secret and key only to the origins it is bound to, the
login's session only where the login allows, through the address guard on every hop, and through the host's gate with
the running tasks. Its response shows the request and the headers as a manifest does, each secret value `****`, and the
server logs none of the body. It follows the rule for a topic's content: an encrypting content store refuses it unless
`data.collector.content.browse.encrypted=true`.

## Encryption of content

The `rawdata` [content store](../glossary.md#content-store) can encrypt at rest the content of every message it writes,
including its manifest. Each content is encrypted with XAES-256-GCM through OpenSSL: a random nonce of 192 bits, from
which each content derives its own key, so one key can encrypt as much as dc will ever write. Each ciphertext names the
key that encrypted it, and is bound to its location: the [topic](../glossary.md#topic), the position and the content's
name. A ciphertext moved to another location, or changed, does not decrypt, and the read fails. The removal of a whole
message is not detected.

The [encryption keys](../glossary.md#encryption-keys) are random 256-bit keys that the operator generates and keeps in a
secret store. `data.collector.content.rawdata.encryption.keys` names the secrets that contain them, newest first,
separated by commas. The first encrypts everything dc writes, and each one decrypts what names it. A secret's name is
the key's id in each ciphertext, 1 to 64 bytes. The other keys configure the store and its guarded memory
([Encryption of content](configuration.md#encryption-of-content-datacollectorcontentrawdataencryption)).

A key is 32 raw bytes, or 44 characters of Base64 for a store that holds only text. One trailing line break after the
Base64 is ignored. The keys are copied from the store's guarded memory into the content store's, never onto the Java
heap, and stay there while the server runs. Generate a key once:

```sh
openssl rand 32 > content-key           # 32 bytes, for a mounted file
openssl rand -base64 32 > content-key   # 44 characters, for a store of text
```

With files the platform mounts:

```properties
data.collector.content.rawdata.encryption.secrets.provider=mounted
data.collector.content.rawdata.encryption.secrets.mounted.directory=/secrets
data.collector.content.rawdata.encryption.keys=content-key
```

The server logs at startup whether content is encrypted, how many keys there are and which one encrypts:

```text
INFO  RawdataContentStoreProvider - Rawdata encryption enabled: true
INFO  RawdataContentStoreProvider - Rawdata encryption: 1 key(s) from the secrets provider mounted, writing with content-key
```

**Encryption fails closed.** Without any `data.collector.content.rawdata.encryption.*` key, content is not encrypted.
Once any of them is set, the server starts only with encryption. It does not start when no store is named, the store
cannot start, no key is named, a name is empty or given twice, a key is not found, or a key is not 32 bytes. The message
names the configuration key or the secret's name, never an encryption key. A run of the image with only
`data.collector.content.rawdata.encryption.keys` set stopped with:

```text
Rawdata encryption is configured, but data.collector.content.rawdata.encryption.secrets.provider is not set
```

**Key rotation.** Add a new secret and put its name first:
`data.collector.content.rawdata.encryption.keys=content-2027-01,content-2026-06`. From then on, writes use the new key,
and what the older keys encrypted is still read. Keep every key for as long as anything it encrypted is kept: losing a
key loses the data. A ciphertext that names a key the list does not have fails the read, naming the key. A recovery
re-encrypts each content with the newest key for the topic it is copied to
([Recover a topic](operations.md#recover-a-topic)).

**A server without the keys** reads an encrypted topic as the stored bytes, so a task on it cannot read where the
topic's last run stopped. It fails before it sends anything and writes nothing to the topic. A topic written encrypted,
submitted again as a task to a server without its keys, failed with:

```text
The last record of the page topic of secrets-test cannot be read as dc wrote it: the content store returns it in another form, such as encrypted content read without its key. Read the topic with the configuration that wrote it
```

Configure the server with the keys and send the task again.

## Client certificates

A specification that calls a service with a client certificate (mutual TLS) names a certificate bundle: the source's
`certificate`, or an `oauth` login's `client certificate` or `client tls`. The server loads its bundles each time a
[task](../glossary.md#task) starts, from a folder or from a secret store. A server with neither refuses a task whose
source names a bundle, and fails the run of a login that names one. Certificate chain validation is always on: a
server's TLS chain is verified up to a trust anchor, never trusted by comparing certificates.

### From a folder

Without `data.collector.ssl-bundle.secrets.provider`, the server looks for bundles in the folder
`data.collector.certs.directory` and the folders under it. Each folder with a file `secret.properties` is a bundle,
named after the folder:

```text
/certs
├── acme-client
│   ├── secret.properties
│   ├── client-key.pem
│   └── client-chain.pem
└── example-org-client
    ├── secret.properties
    ├── client-key.pem
    └── client-chain.pem
```

`secret.properties` is read with the `safe-configuration` store, into guarded memory: one `key=value` on each line,
the value as written. The file names it contains are relative to the bundle's folder:

| Key | Value |
|---|---|
| `private.key` | The file of the private key, in PEM. |
| `public.certificate` | The file of the key's certificate in PEM, with its issuers' certificates in any order. |
| `secret.passphrase` | Optional: the passphrase of an encrypted key. |
| `trust.certificates` | Optional: a PEM file of CA certificates, added to Java's own to verify the servers. |

dc sends a server the key's certificate followed by each issuer certificate that `public.certificate` contains, and
refuses a bundle whose file has no certificate for its key.

```properties
secret.passphrase=changeit
private.key=client-key.pem
public.certificate=client-chain.pem
```

The image declares `/certs` as a volume; set `data.collector.certs.directory=/certs`. A bundle that lacks one of its
files, a `secret.properties` that names no PEM key and certificate, or a second bundle with the same name is logged as a
warning and skipped, and the search stops there: the remaining bundles are not loaded either.

### A PKCS#12 archive

dc reads no PKCS#12 archive (`.p12`, `.pfx`), the format an enterprise certificate is often delivered in. Convert it
once, with OpenSSL, into the key and the certificate chain in PEM, which a bundle names:

```sh
openssl pkcs12 -in bundle.p12 -nocerts -nodes \
  | openssl pkcs8 -topk8 -nocrypt -out key.pem
openssl pkcs12 -in bundle.p12 -nokeys -out chain.pem
```

OpenSSL 3 reads an archive protected with the legacy algorithms (RC2 or 3DES) only with `-legacy` added to both
commands. `key.pem` is then the private key, not encrypted, and is kept as a secret: in a secret store, or in a bundle's
folder that only the server can read. A bundle also reads a key in the older `RSA PRIVATE KEY` or `EC PRIVATE KEY` form,
and an encrypted key with its `secret.passphrase`.

### From a secret store

With `data.collector.ssl-bundle.secrets.provider`, the server reads one bundle from that secret store instead. The
keys under `data.collector.ssl-bundle.` name the bundle and the secrets of its certificate, key, passphrase and CA
certificates, all in PEM
([A bundle in a secret store](configuration.md#a-bundle-in-a-secret-store-datacollectorssl-bundle)). Once
`trust-certificates` is set, a missing or empty secret prevents the bundle from being created.

```properties
data.collector.ssl-bundle.secrets.provider=google-secret-manager
data.collector.ssl-bundle.secrets.project-id=acme-project
data.collector.ssl-bundle.secrets.credentials=metadata
data.collector.ssl-bundle.name=acme-client
data.collector.ssl-bundle.public-certificate=acme-client-certificate
data.collector.ssl-bundle.private-certificate=acme-client-key
```

With `mounted`, each secret is a file in the folder, the PEM files unchanged.

Java's TLS accepts a bundle's secrets only as arrays on the heap. dc copies them there from guarded memory and wipes the
copies once the bundle's TLS context is created. The private key then stays on the heap inside that context, as Java's
TLS requires.

## A journey's network

A browser [journey](../glossary.md#journey) runs a login in a real browser, Chromium, which dc drives through the site's
own login pages. The browser follows its own redirects, so dc cannot check each address itself. The deployment enforces
the guard in three ways, and dc refuses a journey without them:

- **The egress proxy.** The browser's only route out is a proxy that allows the hosts the journeys connect to (the site
  and its identity providers) and refuses loopback, private, link-local, shared and metadata addresses, whatever name
  resolves to them ([egress proxy](../glossary.md#egress-proxy)). `data.collector.browser.chromium.egress-proxy` is its
  `http` URL, and dc sets it on each session. Without it no session opens. Anyone who can connect to a browser's
  DevTools port controls the browser, so put the browser on a network that connects only to the proxy, and publish its
  port nowhere.
- **The allowed origins.** `data.collector.journey.allowed-origins` lists the origins a journey's browser may open,
  separated by commas, as the proxy lists their hosts. Before anything is sent, every URL the journey opens or waits
  for, and the authorization endpoint of a login it runs, must have one of these origins. A URL with another origin, or
  a list that is not set, refuses the run (`journey.origin-not-allowed`).
- **An encrypted topic.** A journey that gives a login its session (`auth name from journey`), or types a secret, runs
  only to an encrypted topic. Without `data.collector.content.rawdata.encryption.keys` the run is refused
  (`journey.not-encrypted`).

A secret a journey types (`type ... from secret 'name'`) is bound by `data.collector.credentials.<name>.origins` to
the origins of the pages it may be typed into. A secret bound to none refuses the run before anything is sent, and dc
checks the page's origin before it types and again after. The compose setup `examples/compose/journey` shows the whole
network: dc, Chromium on an internal network, Squid as the egress proxy, and a site to log in to. Its configuration
has the keys of this section:

```properties
data.collector.browser.chromium.endpoints=http://chromium:9222
data.collector.browser.chromium.egress-proxy=http://egress:3128
data.collector.content.rawdata.encryption.secrets.provider=mounted
data.collector.content.rawdata.encryption.secrets.mounted.directory=/secrets
data.collector.content.rawdata.encryption.keys=content-key
data.collector.secrets.provider=mounted
data.collector.secrets.mounted.directory=/secrets
data.collector.credentials.demo.password.origins=http://site
data.collector.journey.allowed-origins=http://site
```

A journey by requests opens no browser and needs none of this. Its requests are sent as a request function's are,
through the address guard and the bindings above. A `next` of it may not read a name that reads a secret, a setting or
a call (`journey.secret`), since a journey's values are persisted with its progress.
[A login in a browser](journeys.md#a-journey-in-a-browser) describes how a journey is written, and
[Chromium behind an egress proxy](operations.md#chromium-behind-an-egress-proxy-for-journeys) how the browsers are run.

## What to keep safe

- The server's token, the content keys, the certificate bundles and the specifications' secrets, in a secret store
  and nowhere else. Keep a content key for as long as anything it encrypted is kept.
- The bindings under `data.collector.credentials.` and the allow list `data.collector.http.allowed-addresses`. They
  determine where each credential may be sent and what dc may connect to, and an entry that is too broad lets a
  specification send a credential there.
- The logs, when a task runs with `debug` or the level is `DEBUG`: they then contain the sources' responses.
- The plug-in folder. A [plug-in](../glossary.md#plug-in) is code with the server's privileges, and everything under
  `/opt/dc` in the image belongs to root, so the server cannot change what it runs
  ([Adding plug-ins](operations.md#adding-plug-ins)).
- The ports of the browsers and of remote JMX, which have no authentication.
