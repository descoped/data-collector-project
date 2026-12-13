---
title: "Security"
description: "What dc protects and what the operator sets: the token, secrets, credentials, the address guard."
order: 11
section: Operate
---

# Security

This document tells what Data Collector (dc) protects and what the operator of a deployment sets for it: the token
every endpoint of the server requires, the secret stores dc reads its secrets from, the origins and issuers each
credential is bound to, what a connector may ask for, what a redirect carries to another origin, the guard against
private and metadata addresses, what never reaches a log or an answer, the encryption of what dc stores, client
certificates, and the network of a journey's browser. It is for people who run dc and answer for a deployment. Each
key is given its meaning here; [Configuration](configuration.md) has its default and how a key is set.

## About what is shown

- The commands were run against the debug variant of the image, built from the repository, on a port of its own. The
  addresses are written here with the server's port, 9990; nothing else differs.
- The source of the runs was a small HTTP server on the machine that ran the container, which the container reaches
  as `host.docker.internal`, on the ports 19946 and 19947.
- A line of a log is shown without its time, its thread and its colours, and a long line is broken here. A message of
  a failed run is shown as the log gives it after the name of its class.
- An answer is shown without its `Date` header.

## What dc protects

dc reads from sources on the internet with credentials an operator gives it, and stores what it reads. Each of these
is held by dc itself, whatever a [specification](../glossary.md#specification) says:

- Only a client with the server's token can use the server.
- A secret is never a value of dc's configuration. dc reads it from a secret store when it needs it, and the operator
  says where each one may go.
- A credential goes only to the origins or the [issuers](../glossary.md#issuer) the operator binds it to. A
  specification that names a credential with no binding is refused before anything is sent.
- A connector, which is code of a plug-in, never holds a credential. dc applies its logins, and its requests go only
  where those logins may go.
- dc reaches no metadata address unless the operator allows it, and no loopback, private, link-local or shared address
  unless the text of the specification writes that host or the operator allows the address
  ([the address guard](#the-address-guard)).
- No secret and no value of the configuration reaches a log, an exception message, `/health`, a manifest or the answer
  of a [dry run](../glossary.md#dry-run).
- What dc stores can be encrypted, and once encryption is configured nothing is ever written in clear.

An [origin](../glossary.md#origin) is the scheme, host and port of a URL. `https://api.example.no/v1` and
`https://api.example.no:443/v2` are one origin; `http://api.example.no` and `https://files.example.no` are two others.
A binding names origins in that form, such as `https://api.example.no` or `https://api.example.no:8443`, with no path.

## The server's token

Every endpoint of the server requires authentication, `/ping`, `/health` and `/metrics` too. A request is let through
when its `Authorization` header is `Bearer` and the [server's token](../glossary.md#servers-token); any other request
is answered `401 Unauthorized` with `WWW-Authenticate: Bearer realm="data-collector"`. [REST API](rest-api.md) lists
the endpoints.

The token is a secret, so it is never a value of dc's configuration. The configuration names the secret, and the
server reads it at start with the secrets client ([Secret stores](#secret-stores)):

- `data.collector.server.authentication.bearer.secret` is the name of the secret that holds the token.
- `data.collector.server.authentication.secrets.provider` names the secret store the token is read from, and every
  other key under `data.collector.server.authentication.secrets.` is given to that store with
  `data.collector.server.authentication.` taken off: `data.collector.server.authentication.secrets.mounted.directory`
  is the store's `secrets.mounted.directory`.
- `data.collector.server.authentication.safe.*` configures the guarded memory the token is read into
  ([Secrets in guarded memory](#secrets-in-guarded-memory)).
- `data.collector.server.authentication.provider` names the authenticator. The server has one, `bearer`, which is the
  default.

The server keeps only the SHA-256 digest of the token, made in guarded memory, and closes the secret at once. A
request's token is compared by its digest, in constant time. One final line break after the token, which a file often
ends with, is left out. The server does not start when no secret is named, when no secret store has the name the
configuration gives, when the secret is not found, or when the token is shorter than 32 bytes. The message names the
key and the secret, never the token. Without a token the image stops at once with this message:

```text
data.collector.server.authentication.bearer.secret is not set: every endpoint requires authentication, by a token
  the secrets client reads
```

With a folder of secret files, as a Kubernetes or Docker secret or a bind mount gives it, make a token once and give
the server the folder. The container's user (10001) must be able to read the file:

```sh
mkdir -p dc-secrets && openssl rand -hex 32 > dc-secrets/bearer-token
chmod 755 dc-secrets && chmod 644 dc-secrets/bearer-token
docker run -d --name dc -p 127.0.0.1:9990:9990 -v "$PWD/dc-secrets:/dc-secrets:ro" \
  -e DC_data.collector.server.authentication.secrets.provider=mounted \
  -e DC_data.collector.server.authentication.secrets.mounted.directory=/dc-secrets \
  -e DC_data.collector.server.authentication.bearer.secret=bearer-token \
  data-collector
```

A client sends the content of the file:

```console
$ curl -si http://127.0.0.1:9990/ping
HTTP/1.1 401 Unauthorized
Connection: keep-alive
WWW-Authenticate: Bearer realm="data-collector"
Content-Length: 0

$ curl -si -H "Authorization: Bearer $(cat dc-secrets/bearer-token)" http://127.0.0.1:9990/ping
HTTP/1.1 200 OK
Connection: keep-alive
Content-Length: 0
```

To change the token, write the new one to the secret and restart the server. It reads the token at start only.

## CORS and JMX

CORS is off. A browser on another origin cannot read the server's answers until
`data.collector.server.cors.allow.origin` is set. That key is a list of regular expressions separated by commas, with
no space around a comma, and an `Origin` that one of them matches in full is allowed.
`data.collector.server.cors.allow.methods` and `data.collector.server.cors.allow.headers` are the methods and headers
a preflight may ask for, `data.collector.server.cors.allow.credentials` set to `true` adds
`Access-Control-Allow-Credentials: true`, and `data.collector.server.cors.allow.max-age` is how long a browser may keep
a preflight's answer (`PT15M` by default). A preflight (`OPTIONS` with an `Origin`) from an allowed origin, for an
allowed method and allowed headers, is answered `204` without the token. Every other request still needs it.

JMX is off in every image. Only the debug image has the parts of Java that remote JMX needs, and nothing turns them on
but options the operator gives the JVM in `JAVA_TOOL_OPTIONS`. Remote JMX with no password and no TLS lets anyone who
reaches its port control the JVM, so publish that port on the machine's loopback address only.
[Diagnostics with the debug image](operations.md#diagnostics-with-the-debug-image) shows how.

## Secret stores

dc reads every secret with the secrets client, which keeps a secret's value, and the credentials that reach a store,
in guarded native memory outside the Java heap. A secret store is chosen by a provider name. The image has four:

| Provider | Where the secrets are | Credentials of the process |
|---|---|---|
| `mounted` | Files the platform mounts in a folder: a Kubernetes or Cloud Run secret volume, the Secrets Store CSI driver, a Docker bind mount. The name of a secret is its path under the folder (`secrets.mounted.directory`). The store is read-only. | None. |
| `google-secret-manager` | Google Secret Manager (`secrets.project-id`, `secrets.credentials`). | The metadata server on Google Cloud (`secrets.credentials=metadata`), or for development the file `gcloud auth application-default login` writes. A service account's key file is refused. |
| `aws-secrets-manager` | AWS Secrets Manager (`secrets.region`, `secrets.credentials`). | The role of an ECS task or EKS Pod Identity (`container`), the metadata of an EC2 instance (`instance`) or a shared credentials file (`profile`). Keys in environment variables only with `secrets.credentials=environment`. |
| `safe-configuration` | A local file of `key=value` lines (`secrets.property-resource-path`), for development and tests. | None. |

The keys of each provider are in the secrets client's documentation
([secrets-client](https://github.com/descoped/secrets-client-project)). Where the platform mounts secrets as files,
`mounted` is the strongest choice: the process holds no credential and has no network code for its secrets.

dc opens a secret store in five places, each configured by keys of its own. Every key under the prefix is given to the
store with the prefix's first part taken off, so `data.collector.content.rawdata.encryption.secrets.region` is the
store's `secrets.region`:

| What is read | The store's keys | Its guarded memory |
|---|---|---|
| The server's token | `data.collector.server.authentication.secrets.*` | `data.collector.server.authentication.safe.*` |
| The secrets of specifications: `secret '...'`, a login's client key, client secret and refresh token, a signer's key, a secret a journey types | `data.collector.secrets.*` | `data.collector.safe.*` |
| The keys that encrypt content | `data.collector.content.rawdata.encryption.secrets.*` | `data.collector.content.rawdata.encryption.safe.*` |
| A certificate bundle | `data.collector.ssl-bundle.secrets.*` | `data.collector.ssl-bundle.safe.*` |
| The password of the store of host state `postgres`, whose secret `data.collector.limits.postgres.password` names | `data.collector.limits.postgres.secrets.*` | `data.collector.limits.postgres.safe.*` |

`data.collector.secrets.provider` names the store of a specification's secrets. Without it, a specification that reads
a secret fails when it reads it, with "A secret cannot be read: the worker has no secrets provider". The store is
opened at a run's first read and closed when the run ends. `mounted` gives a secret exactly as the file holds it, a PEM
key with its line breaks too; `safe-configuration` holds one line for each secret, so a key there is a JWK or a PEM on
one line. A private key that a login's `client key` or a signer's `key` names is a JWK or PKCS#8, in PEM
(`-----BEGIN PRIVATE KEY-----`) or DER. A key in the older `RSA PRIVATE KEY` or `EC PRIVATE KEY` form is written as
PKCS#8 once: `openssl pkcs8 -topk8 -nocrypt -in old.pem -out key.pem`.

Never give a secret to the server in an environment variable or a configuration file of dc. The JVM keeps both as
text on its heap, and the content stores, fetchers and stores of host state of plug-ins are given the whole
configuration.

Not finished: the `postgres` provider of the rawdata client, which stores content in PostgreSQL, reads its password
from the configuration key `postgres.driver.password`. A deployment that stores content in PostgreSQL gives that
password as a configuration value until the provider reads it from a secret store.

## Secrets in guarded memory

A secret is read into memory outside the Java heap, which the secrets client locks so that it is never swapped to
disk, and dc uses it there and closes it, which wipes it. What must pass the heap, the text of a request that carries a
secret, is copied as late as it can be and wiped when it is sent, where dc owns the copy. This needs three things of
the platform. The server needs native access, which the image gives `java`. A secret store reached over the network
(`google-secret-manager`, `aws-secrets-manager`) needs OpenSSL 3, which every variant of the image has. The process
must be allowed to lock a little memory: a container whose limit of locked memory is too small fails with
`Cannot lock`. Raise the limit (`docker run --ulimit memlock=8388608`, `ulimits: memlock:` in a compose file), or set
`safe.memory.lock=preferred` under the prefix of the store's guarded memory, such as
`data.collector.safe.memory.lock=preferred`, which uses memory that is not locked when it must, and accepts that it may
be swapped. [Architecture](../developer/architecture.md) lists where each secret is on the heap.

## Secrets in a specification

A specification reads a [secret](../glossary.md#secret) with `secret 'name'`: as the default of a parameter, in a
header, a URL or a body, or as an argument of a function or a signer
([The core of the language](../language/core.md)). This specification sends one in a header of its source:

```dc
specification SECRETS "Items with a key" {
  uses api 1, jq 1
  topic "secrets-test"
  parameter apiKey = secret 'api-key'

  source "http://host.docker.internal:19946" {
    header X-Api-Key = "${apiKey}"
  }

  get items "/v1/items" {
    items jq '.items[]' key jq '.id' {
      store item
    }
  }
}
```

The operator binds each such secret to the origins of the requests it may go into:

```properties
data.collector.credentials.api-key.origins=http://host.docker.internal:19946
```

`data.collector.credentials.<name>.origins` lists origins separated by commas or spaces. An entry that is not an
origin (an `http` or `https` URL with a host and an optional port, and nothing more) fails each task when its worker is
made, and the message names the key, never its value.

dc holds a secret to its binding in two steps:

- **Before the run sends anything**, every `secret '...'` of the specification must be bound to origins. A secret
  bound to no origin refuses the run, with a message that names where the secret is in the text and its name. The
  specification above, on a server with no binding, failed with:

  ```text
  The secret 'api-key' in parameters[apiKey] is bound to no origin: the operator binds a secret to the origins of the
    requests it may go into with data.collector.credentials.api-key.origins
  ```

- **Before each request is sent**, every secret the request reads, directly, through a name that holds one or through
  the argument of a call, must be bound to the request's origin. A request to another origin fails before it is sent,
  and the message names the secret and the origin, never a value. With the secret bound to `https://api.example.no`
  only, the run failed with `The secret api-key may not go to http://host.docker.internal:19946`. A login's own
  requests, and the headers a login gives, are checked the same way.

A secret stays secret wherever it goes. A parameter whose default reads one, and a header or an argument that reads
one, is secret whatever its name. A secret never goes to what dc stores, a [page mark](../glossary.md#page-mark), a
query, a topic's name or the source's URL. A task whose topic reads a secret is refused with `400`, and a run that
comes to a source's URL or a query's binding that reads one fails there, with a message that names the place, never
the value. A dry run shows `****` in a secret's place and reads no secret.

Not finished: `POST /specifications/validate` and the image's check of specification files do not report a secret in
a topic, the source's URL or a query's binding. They answer that such a text is valid, and the task or its run is
refused as above.

A name bound to issuers only ([below](#a-logins-credentials-and-their-issuers)) is a login's credential, and
`secret 'name'` cannot read it.

## A login's credentials and their issuers

An `oauth` [login](../glossary.md#login) proves itself to its issuer with a credential the text names: a certificate
bundle (`client certificate "bundle"`, `client tls "bundle"`), a private key (`client key "name"`), a shared secret
(`client secret "name"`) or a refresh token (`grant refresh token "name"`). The key, the client secret and the refresh
token are read from the store of the specification's secrets. The operator binds each credential, by the name the
text gives it, to the issuers it may go to ([credential binding](../glossary.md#credential-binding)):

```properties
data.collector.credentials.ssb-test-certs.issuers=https://test.maskinporten.no/
data.collector.credentials.example-signing-key.issuers=https://login.example.org/tenant
```

`data.collector.credentials.<name>.issuers` lists issuers separated by commas or spaces, each written exactly as the
login writes it. At the start of a run, before anything is sent, the credential of every `oauth` login the text
declares must be bound to its issuer, whether a request uses the login or not. A login whose issuer is not listed for
its credential, or whose credential has no binding, fails the run, and the message names the login and the
credential, never the issuer. So a text cannot send a bundle, a key or a secret to an issuer the operator did not name.

What goes where:

- The grant and the client's proof go only to the `https` token endpoint that the issuer's own metadata names.
- A client secret goes only as `Authorization: Basic` to that token endpoint, never in a form, to the metadata or to
  the source.
- A private key is read into guarded memory when it signs, and closed when the signature is made.
- The session the login gets, its `Authorization` header and DPoP proofs, goes only to the origin of the source's URL
  and the origins the login lists with `for`. A request with the login to any other origin fails before it is sent.
- The key of `bind dpop` is made for the run and lives in memory only. A proof is never logged or shown.
- dc's own requests for an `oauth` login, to the issuer's metadata and its token endpoint, follow no redirect.

A refresh token that the issuer rotates is written back to the secret store as a new version, as soon as the issuer's
answer is read and before the new access token is used. A failed write fails the run. A login with a refresh token
therefore needs a store that can write (`safe-configuration`, `google-secret-manager`, `aws-secrets-manager`, with the
right to add a version); `mounted` is read-only and refuses it. To prove that the store can write, dc writes the
version it holds back once for each store and name in the life of the server, at the first run that holds the token.

A refresh token that rotates is used by one run at a time, since an issuer that sees a used refresh token again may
revoke the grant. A task whose refresh token another running task of the server uses is refused before it sends
anything. Instances of dc that share a [store of host state](../glossary.md#store-of-host-state) renew it under a lock
in that store, which holds a hash of the token's name and nothing of the token. The refresh token a person's login
through a journey gets is held in guarded memory for the run, and never written to a store.

A login by requests, which posts a password or a key to a source, reads it with `secret '...'`, and that secret is bound
to origins as [above](#secrets-in-a-specification). [Logins](logins.md) tells how each login is written and run.

## A signer's key

A [signer](../glossary.md#signer) adds the headers that sign a request, and is a [plug-in](../glossary.md#plug-in) of
the deployment. An argument of a signer of the type `key` names a private key in the store of the specification's
secrets. The signer gets something that signs with the key and never the key itself. The same key `.origins` binds
the key to the origins of the requests it may sign:

```properties
data.collector.credentials.api-signing-key.origins=https://api.example.no
```

A key bound to no origin, or to issuers only (a login's client key), refuses the run before anything is sent. A request
to another origin fails before it is signed, with "The key name may not sign a request to https://host". So a text
cannot have a stored key sign for an origin of its own choosing. [api 1](../language/api.md) has the words of a signer.

## A connector's logins and asks

A [connector](../glossary.md#connector) is a plug-in's feature that walks one product, such as SharePoint Online. Its
code runs in the server, and dc gives it no credential. The connector asks dc for each request, and dc adds the login,
sends it through the [address guard](#the-address-guard), the limits of its host and its redirects, and gives the
connector the answer. dc holds every connector to these rules, whatever its code does:

- **No secret in its block.** No value of the connector's block reads a `secret '...'`, directly or through a parameter
  (`connector.secret`). A connector's credentials are its logins'. A value reads a `setting '...'` or calls a function
  only in a slot the connector keeps hidden (`connector.hidden-value`). What such a value gives is masked in the logs,
  the messages, `/health` and the manifests of the requests that carry it, and no redirect carries a header that holds
  it to another origin.
- **Its logins.** The block's `auth` line names the login of its requests. Its session goes to the origin of the
  source's URL and to the origins the login lists with `for`. A word of the connector may name a second login in a slot
  for a login. That login lists its origins with `for` (`connector.login-origins`), and its session goes to them and
  nowhere else, the source's origin included. A `401` renews the login of that request alone.
- **Where it asks.** A request with the block's login goes to a path after the source's URL, to the source's origin or
  to an origin the login lists. A request with a second login goes only to an origin that login lists. Any other URL
  (`connector.origin`), and a login the block does not name (`connector.login`), stops the walk and fails the run
  before the request is sent.
- **No credential in a header.** A request of a connector fails the run before it is sent (`connector.header`) when
  it has a header that may carry a credential: `Authorization`, `Proxy-Authorization`, `Cookie`, a header that
  `data.collector.secret-headers` names, or a header whose name holds `key`, `token`, `secret`, `signature` or
  `password` in any case, such as `X-Api-Key`. It fails the same way with a header that dc or the HTTP client sets:
  `Host`, `Connection`, `Content-Length`, `Content-Type` (dc sets it from the body of the ask), `Expect`, `Upgrade`,
  `Transfer-Encoding`, `TE` and `Trailer`.
- **No cookies.** The cookies a source sets are not kept and not given to the connector.
- **Its own configuration only.** A connector reads only the keys under `data.collector.connector.<name>.`, such as
  `data.collector.connector.sharepoint.` for `sharepoint 1`. No other key of the configuration is given to it.

Each `oauth` login the text declares needs its credential bound to its issuer
([above](#a-logins-credentials-and-their-issuers)), so declare a login only when a line uses it. A second login named in
a slot without `for` is refused when the text is checked. `POST /specifications/validate` gave a text whose line
`site-permissions sites with auth sharepoint-rest` names a login without `for` the diagnostic
`connector.login-origins`, with this message:

```text
The login of the line site-permissions of the connector contoso names the login sharepoint-rest, which lists no
  origin with for: a login beside the block's own goes only to the origins it lists, never to the source's
```

[The connector's logins](connectors.md#the-connectors-logins) tells how a text names them, and
[`sharepoint 1`](../../plugins/connector-sharepoint/docs/sharepoint.md) what that connector stores of who has access,
and which sharing links it leaves out because they work as credentials.

## Where credentials go

Besides the bindings the operator sets, each credential of a specification goes only where it belongs:

| What | Goes to |
|---|---|
| The source's headers and the source's signer | Requests to the origin of the source's URL, through dc's own HTTP client. |
| A login's headers, its session and its cookies | Requests that name the login and go to the origin of the source's URL or to one the login lists with `for`; a cookie only where its own `Domain`, `Path` and `Secure` allow too. A login a connector names in a slot for a login goes only to the origins it lists. |
| A request's own headers | That request; but a secret one reads only to an origin the secret is bound to. |
| A secret (`secret '...'`) | Requests to the origins its `.origins` lists. |
| A signer's key | Signs requests to the origins its `.origins` lists. |
| A login's grant and client proof | The issuer's `https` token endpoint, for an issuer its `.issuers` lists. |
| A request through a fetcher of a plug-in (`fetch with`) | Its own headers and the values of its options only. A login, a signer, a secret header and a request to a source that signs are refused (`fetch.credentials`). |
| The headers dc adds: `User-Agent`, `Accept`, `Accept-Encoding`, and `Accept-Language` when it is configured | Every request that does not set them. |

The client certificate of a bundle is not bound. Java's HTTP client offers it to any server that asks for one in a TLS
handshake. It is not a secret: its private key never leaves dc, and a server that is sent the certificate learns who dc
is and nothing it could sign with.

## Redirects and credentials

dc follows each [redirect](../glossary.md#redirect) itself (301, 302, 303, 307, 308), one hop at a time and at most
`data.collector.http.redirects.max` hops for a request. It never follows a redirect from `https` to `http`, a loop, or
one hop past the most. Each hop goes through [the address guard](#the-address-guard) and carries only what may go to
its origin:

- The source's headers and the signer go only to the request's own origin. The signer signs each hop anew.
- A login's session goes only to the origins of the login, and only when every secret it read may go there.
- A header of the request's own goes to another origin only when it may: one that is secret by its name, or that holds
  a setting or a call, stays at the request's own origin, and one that reads a secret goes only to an origin the
  secret is bound to.

What a hop leaves out is logged at `INFO` by its name and the origin, never a value. The specification of
[Secrets in a specification](#secrets-in-a-specification), with its request redirected to another port, logged:

```text
INFO  RequestSender - The redirect to http://host.docker.internal:19947 leaves out what may not go there: the
  source's headers [X-Api-Key]
```

A body or a URL cannot be left out, so a redirect fails the request before the hop is sent (`redirect.secret`) when:

- a 307 or 308 keeps a body that reads a secret not bound to the hop's origin;
- the hop repeats the request's path and query, which read a secret not bound to the hop's origin;
- the request goes through a fetcher whose options read a secret not bound to the hop's origin.

A redirect to another origin than the request's is stored and shown by its origin alone, `https://files.example/****`:
in the [manifest](../glossary.md#manifest)'s `final-url`, the logs (`debug` too), a failure and `/health`. A
pre-signed download (an object store's, a file service's) puts a signature in the path or the query of the URL it
redirects to, and that URL gives the file to anyone who holds it while it lasts. A redirect to the request's own origin
is kept as it is. A crawl keeps the final URL whole, in its manifest and in a failure and `/health` alike: it is the
document's identity, a crawl follows a redirect only within its scope, and a recrawl reads it back. A journey stores
the page its browser ends on the same way: by its origin alone when it is at another origin than the journey's.

[api 1](../language/api.md) has the rules of redirects as a writer of specifications meets them.

## The address guard

Before each hop of every request is sent, the first included, dc resolves the host and checks its addresses
([address guard](../glossary.md#address-guard)). A host the text of the specification does not write is refused when
one of its addresses is one of these:

| Kind | Addresses |
|---|---|
| loopback | `127.0.0.0/8`, `::1` |
| link-local | `169.254.0.0/16`, `fe80::/10` |
| private | `10.0.0.0/8`, `172.16.0.0/12`, `192.168.0.0/16`, `fc00::/7` |
| shared | `100.64.0.0/10` |
| unspecified | `0.0.0.0/8`, `::` |
| multicast or broadcast | `224.0.0.0/4`, `ff00::/8`, `255.255.255.255` |
| a cloud's metadata service | `169.254.169.254`, `fd00:ec2::254`, `100.100.100.200`, and `metadata.google.internal` by its name |

A host the text does not write is one that a value, a setting or a call fills in (a link in a source's answer, for
example), and one a redirect leads to. An IPv4 address inside an IPv6 one (`::ffff:10.0.0.1`, or behind the NAT64
prefix `64:ff9b::/96`) is read as the IPv4 address. The refusal (`address.refused`) names the origin and the kind of
address, never an address the name resolved to, and the request is not tried again. A run whose source linked to
`http://10.0.0.5/doc/1` failed with:

```text
address.refused: http://10.0.0.5 is a private address, which dc does not reach unless the operator allows it
  (data.collector.http.allowed-addresses)
```

A host the text does not write whose name cannot be resolved is refused too (`address.unresolved`), since its
addresses cannot be checked. That fails the attempt, and a later attempt may succeed.

**A host the text writes** is the author's choice and passes, so a deployment's own private service that a
specification names needs no entry. These are written hosts: the host of the source's URL, of a `limits for` block,
of an origin a login lists, of an `oauth` login's issuer, of a crawl's URL and its scope, and the host of a request's
URL whose scheme and host come before its first `${`. `https://api.example.no/v1/${id}` writes `api.example.no`;
`${link}` and `https://${host}/v1` write none. A metadata service is refused for a written host too, by its name, its
address and what its name resolves to. A written host that a [fetcher](../glossary.md#fetcher) of a plug-in fetches is
checked for a metadata service by its name and an address in the URL only, since dc does not connect to it.

**A host that is a number** but not an IPv4 address in its one canonical form (four decimal parts from 0 to 255,
without a leading zero) is refused on every request, a written one too. `2852039166`, `169.254.43518`,
`0xa9.0xfe.0xa9.0xfe` and `0251.0376.0251.0376` are each `169.254.169.254` to a browser or the C library, which a
fetcher of a plug-in may use.

**An `oauth` login's token endpoint** comes from the issuer's metadata, not from the text. On a host other than the
issuer's, the token endpoint gets the whole guard, so an issuer inside the deployment's network needs its address in
the allow list.

**The allow list.** `data.collector.http.allowed-addresses` lets a deployment reach its own private services through a
host the text does not write, or through a redirect. It lists blocks of addresses (`10.20.0.0/16`), single addresses
and host names, separated by commas or spaces, and is empty by default. A host whose every address is in a listed
block passes, and so does a host listed by its name. Either passes a metadata service too, so never list a block or a
name that holds one. An entry that is none of these fails each task when its worker is made, and the message names
the key and the entry's number, never its value.

**The host mapping.** An origin that `data.collector.http.host-mapping` sends to another address passes the guard: dc
never connects to the addresses of its name, and where the mapping sends it is the operator's choice.

**What the guard does not remove.** dc checks the addresses its resolver gives just before a hop is sent, and Java's
HTTP client resolves the name again when it connects. A name whose answer changes between the two, with a short time
to live of its own (DNS rebinding), can lead a request to an address the guard would refuse. Where that matters, run
dc where its network cannot reach what it must not, behind an egress firewall or a network policy that blocks the
private and metadata ranges. That also covers what a fetcher of a plug-in sends. The browser of a crawl reaches only
the page's origin or what the guard allows ([Crawling](crawling.md#pages-made-by-scripts-the-browser)).

## What never reaches a log or an answer

dc keeps secrets out of its logs, its exception messages, `/health`, the manifests it stores with each message, and the
answer of a dry run:

- **Secret headers** keep their names, and their values become `****`. A header is secret when it is `Authorization`,
  `Proxy-Authorization`, `Cookie` or `Set-Cookie`, when its name contains `key`, `token`, `secret`, `signature` or
  `password` in any case, when `data.collector.secret-headers` names it (a list separated by commas, for a service
  whose security scheme uses a header of its own), when a login gives it, or when a signer adds it.
- **URLs** in logs and messages keep the scheme, host, path and the names of query parameters. Query values and user
  information become `****`, and the fragment is left out. What a secret, a setting or a call wrote into a URL, its
  path too, is `****` there. A manifest keeps the URL as it was sent, with `****` for what reads a secret. A redirect
  to another origin is shown and stored by its origin alone, but for a crawl's
  ([Redirects and credentials](#redirects-and-credentials)).
- **Bodies and documents** are told by their length and content type, never their content: a failed status, a failed
  query, a retry. The body of a failed status is logged at `DEBUG`, which the image's log configuration writes only
  when the operator sets the level to `DEBUG` (`LOG4J_LEVEL`, [Logs](operations.md#logs)). A token endpoint's error
  body can echo the credentials it was sent, so keep the level at `INFO` where the log may not hold them.
- **A failed query** gives the class of the parser's failure and its line and column, never the parser's message,
  which can quote the document.
- **A token endpoint's error** is logged at `WARN` with its status, its `error` and its `error_description`, with every
  value the token request sent masked out of the description. The run's failure holds the status and the code only.
- **A login** keeps its `next` values to itself, and the headers it gives are secret headers.
- **A signer's** arguments and the names they read are secret everywhere. A signer that fails is told by its name and
  the class of what it threw, never its message.
- **A value that fails** is told by its field and its name, setting or function, never a value. A value a task gives a
  parameter (`PUT /tasks?name=value`) is not logged.
- **The configuration**: `/health?config` gives every key with the value `****`.
- **A dry run** (`POST /specifications/dry-run`) reads no `setting '...'` from the server's configuration, reads no
  secret, runs no login and calls no signer. It shows each secret header, each header of a login and each header a
  signer adds as `****`, and in a request's URL each secret name, each setting and each call as `****`. It logs
  nothing of its body.

The exceptions are the headers the operator sets for every host, the `User-Agent` with its contact and
`Accept-Language`, and the task setting `debug`. A task given `debug=true` logs each answer of its request functions
and feeds at `INFO`: its status, its URL masked, the run's values with the secret ones masked, and the body whole. A
source's documents may hold personal data or tokens of the source's own, so give `debug` only where the log may hold
them. The specification of [Secrets in a specification](#secrets-in-a-specification), run with `debug=true`, logged:

```text
INFO  Functions -
State:
    URL [200]: http://host.docker.internal:19946/v1/items
    Variables: apiKey=****
    Body: {"items": [{"id": "1"}, {"id": "2"}]}
```

A run of the image with the token of [above](#the-servers-token) gave every key under `configuration` on
`/health?config` as `****`, the keys of the image's defaults, the JVM's system properties and these among them:

```json
{
  "data.collector.server.port": "****",
  "data.collector.server.host": "****",
  "data.collector.server.authentication.secrets.mounted.directory": "****",
  "data.collector.server.authentication.secrets.provider": "****",
  "data.collector.server.authentication.bearer.secret": "****"
}
```

## Encryption of content

The `rawdata` [content store](../glossary.md#content-store) can encrypt the content of every message it writes, its
manifest too. Each content is encrypted with XAES-256-GCM through OpenSSL: a random nonce of 192 bits, from which each
content gets a key of its own, so one key can encrypt as much as dc will ever write. Each ciphertext names the key that
made it, and is bound to its place: the [topic](../glossary.md#topic), the position and the content's name. A
ciphertext moved to another place, or changed, does not decrypt, and the read fails. A message removed whole is not
detected.

The [encryption keys](../glossary.md#encryption-keys) are random 256-bit keys that the operator makes and keeps in a
secret store:

- `data.collector.content.rawdata.encryption.secrets.provider` names the store, and the other keys under
  `data.collector.content.rawdata.encryption.secrets.` are given to it with `data.collector.content.rawdata.encryption.`
  taken off.
- `data.collector.content.rawdata.encryption.keys` names the secrets that hold the keys, newest first, separated by
  commas. The first encrypts everything dc writes; each one decrypts what names it. A secret's name is the key's id in
  each ciphertext, 1 to 64 bytes.
- `data.collector.content.rawdata.encryption.safe.*` configures the guarded memory the keys are held in.

A key is 32 bytes as they are, or 44 characters of Base64 for a store that holds only text; one final line break after
the Base64 is left out. The keys go from the store's guarded memory into the content store's, never onto the Java
heap, and stay there while the server runs. Make a key once:

```sh
openssl rand 32 > content-key           # 32 bytes, for a mounted file or a binary secret
openssl rand -base64 32 > content-key   # 44 characters and a line break, for a store of text
```

With files the platform mounts:

```properties
data.collector.content.rawdata.encryption.secrets.provider=mounted
data.collector.content.rawdata.encryption.secrets.mounted.directory=/secrets
data.collector.content.rawdata.encryption.keys=content-key
```

The server logs at start whether content is encrypted, how many keys there are and which one writes. This run mounted
one key:

```text
INFO  RawdataContentStoreProvider - Rawdata encryption enabled: true
INFO  RawdataContentStoreProvider - Rawdata encryption: 1 key(s) from the secrets provider mounted,
  writing with content-key
```

**Encryption fails closed.** Without any `data.collector.content.rawdata.encryption.*` key, content is not encrypted.
Once any of them is set, the server starts only with encryption. No store named, a store name no provider has, a store
that cannot start, no key named, an empty name or a name given twice, a key that is not found, or a key that is not 32
bytes (or Base64 of 32 bytes) stops it. The message names the key or the secret's name, never a key. Content is never
written in clear instead. A run of the image with only `data.collector.content.rawdata.encryption.keys` set stopped
with:

```text
Rawdata encryption is configured, but data.collector.content.rawdata.encryption.secrets.provider is not set
```

**Changing the key.** Add a new secret and put its name first:
`data.collector.content.rawdata.encryption.keys=dc-2027-01,dc-2026-06`. What is written from then on uses the new key,
and what the older keys wrote is still read. Keep every key for as long as anything it encrypted is kept: a key that is
lost is data that is lost. A ciphertext that names a key the list does not have fails the read, naming the key, and no
other key is tried. A recovery (`/recovery`) decrypts each content where it was stored and encrypts it again with the
newest key for the topic it is copied to, so a key must stay listed for as long as a topic it encrypted may be
recovered.

**A server without the keys.** A server with no `data.collector.content.rawdata.encryption.*` key reads an encrypted
topic as the bytes that are stored, so a task on it cannot read where the topic's last run stopped. It fails before it
sends anything and writes nothing to the topic. The topic `secrets-test`, written encrypted, and given again as a task
to the same server without its keys, failed with:

```text
The last record of the page topic of secrets-test cannot be read as dc wrote it: the content store gives it in another
  form, such as encrypted content read without its key. Read the topic with the configuration that wrote it
```

Give the server the keys and send the task again; a new topic would be written in clear beside the encrypted one.

## Client certificates

A specification that calls a service with a client certificate names a certificate bundle: the source's `certificate`,
or an `oauth` login's `client certificate` or `client tls`. The server loads its bundles each time a
[task](../glossary.md#task) starts, in one of two ways. A server with neither refuses a task whose source names a
bundle, and fails the run of a login that names one. A server's TLS chain is always verified up to a trust anchor,
never trusted by comparing certificates.

### From a folder

Without `data.collector.ssl-bundle.secrets.provider`, the server looks for bundles in the folder
`data.collector.certs.directory` and the folders under it. Each folder with a file `secret.properties` is a bundle,
named after the folder:

```text
/certs
├── ske-test-certs
│   ├── secret.properties
│   ├── testauth-key.pem
│   └── testauth-public.pem
└── ssb-test-certs
    ├── secret.properties
    ├── ssb-test-chain.pem
    └── ssb-test-key.pem
```

`secret.properties` is read with the `safe-configuration` store, into guarded memory: one `key=value` on each line,
the value as written. The file names it gives are relative to the bundle's folder.

| Key | Value |
|---|---|
| `private.key` | the file of the private key, in PEM |
| `public.certificate` | the file of the key's certificate, in PEM, with its issuers' certificates in any order: dc shows the server the key's certificate and then each issuer's that the file holds, and refuses a bundle whose file has no certificate of its key |
| `secret.passphrase`, optional | the passphrase of an encrypted key; a key that is not encrypted has none |
| `trust.certificates`, optional | a PEM file of CA certificates, added to Java's own to verify the servers the bundle is used with |

```properties
secret.passphrase=changeit
private.key=testauth-key.pem
public.certificate=testauth-public.pem
```

The image declares `/certs` as a volume; set `data.collector.certs.directory=/certs`. A bundle that lacks one of its
files, a `secret.properties` that names no PEM key and certificate, or a second bundle of the same name is logged as a
warning and skipped, and the search stops there: bundles it had not reached are not loaded either.

### A PKCS#12 archive

dc reads no PKCS#12 archive (`.p12`, `.pfx`), the form an enterprise certificate is often delivered in. It is converted
once, with OpenSSL, into the key and the certificate chain in PEM, which a bundle names:

```sh
openssl pkcs12 -in bundle.p12 -nocerts -nodes | openssl pkcs8 -topk8 -nocrypt -out key.pem
openssl pkcs12 -in bundle.p12 -nokeys -out chain.pem
```

OpenSSL 3 reads an archive protected the old way (RC2 or 3DES) only with `-legacy` added to both commands.
`key.pem` is then the private key, not encrypted, and is kept as a secret: in a secret store, or in a bundle's folder
that only the server can read. A bundle also reads a key in the older `RSA PRIVATE KEY` or `EC PRIVATE KEY` form, and
an encrypted key with its `secret.passphrase`.

### From a secret store

With `data.collector.ssl-bundle.secrets.provider`, the server reads one bundle from that secret store instead. The other
keys under `data.collector.ssl-bundle.secrets.` are given to the store with `data.collector.ssl-bundle.` taken off, and
`data.collector.ssl-bundle.safe.*` configures its guarded memory. The bundle is described by these keys:

- `data.collector.ssl-bundle.name` is the bundle's name, by which a specification names it.
- `data.collector.ssl-bundle.public-certificate` and `data.collector.ssl-bundle.private-certificate` name the secrets of
  the bundle's certificate and key, in PEM.
- `data.collector.ssl-bundle.passphrase` names the secret of the passphrase of an encrypted key; a key that is not
  encrypted needs none.
- `data.collector.ssl-bundle.trust-certificates` names the secret of the bundle's CA certificates in PEM. Once the key
  is set, a missing or empty secret stops the bundle from being made.

```properties
data.collector.ssl-bundle.secrets.provider=google-secret-manager
data.collector.ssl-bundle.secrets.project-id=my-project
data.collector.ssl-bundle.secrets.credentials=metadata
data.collector.ssl-bundle.name=ssb-test-certs
data.collector.ssl-bundle.public-certificate=ssb-test-certificate
data.collector.ssl-bundle.private-certificate=ssb-test-private-key
```

With `mounted`, each secret is a file in the folder, the PEM files as they are.

Java's TLS takes a bundle's secrets only as arrays on the heap. dc copies them there from guarded memory and wipes the
copies once the bundle's TLS context is made; the private key then lives on the heap inside that context, as Java's TLS
needs it.

## A journey's network

A [journey](../glossary.md#journey) in a browser runs a login in a real browser, Chromium, which dc drives through the
site's own login pages as the journey's steps say. The browser follows its own redirects, so dc cannot guard each
address itself. The deployment holds the guard in three ways, and dc refuses a journey without them:

- **The egress proxy.** The browser's only way out is a proxy that allows the hosts the journeys go to (the site and
  its identity providers) and refuses loopback, private, link-local, shared and metadata addresses whatever name leads
  there ([egress proxy](../glossary.md#egress-proxy)). `data.collector.browser.chromium.egress-proxy` is that proxy's
  `http` URL as the browser reaches it, and dc sets it on each session. Without it no session opens.
  `data.collector.browser.chromium.endpoints` lists the browsers' DevTools servers. Anyone who reaches a browser's
  DevTools port drives the browser, so put the browser on a network of its own that reaches only the proxy, and
  publish its port nowhere.
- **The allowed origins.** `data.collector.journey.allowed-origins` lists the origins a journey's browser may open,
  separated by commas: the sites and their identity providers, as the proxy lists their hosts. Before anything is
  sent, every URL the journey opens or waits for, and the authorization endpoint of a login it runs, must have one of
  these origins. One that does not, or a list that is not set, refuses the run (`journey.origin-not-allowed`).
- **An encrypted topic.** A journey that gives a login its session (`auth name from journey`), or types a secret, runs
  only to a topic that is encrypted. Without `data.collector.content.rawdata.encryption.keys` the run is refused
  (`journey.not-encrypted`).

A secret a journey types (`type ... from secret 'name'`) is read from the store of the specification's secrets and
bound by `data.collector.credentials.<name>.origins` to the origins of the pages it may be typed into. A secret bound to
none refuses the run before anything is sent, and dc checks the page's origin before it types and again after. The
compose setup `examples/compose/journey` shows the whole network: dc, Chromium on an internal network, Squid as the
egress proxy, and a site to log in to. Its configuration has the keys of this section:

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

A journey by requests opens no browser and needs none of this. Its requests go out as a request function's do, through
the address guard and the bindings above. A `next` of it may not read a name that reads a secret, a setting or a call
(`journey.secret`), since the values of a journey are kept with what it has done.

[Logins](logins.md#a-login-in-a-browser) tells how a journey is written, and
[Running dc](operations.md#chromium-behind-an-egress-proxy-for-journeys) how the browsers are deployed.

## What to keep safe

- The server's token, the content keys, the certificate bundles and the secrets of specifications, in a secret store
  and nowhere else. A content key must be kept for as long as anything it encrypted is kept.
- The bindings under `data.collector.credentials.` and the allow list `data.collector.http.allowed-addresses`. They say
  where each credential may go and what dc may reach, and an entry that is too wide lets a specification send a
  credential there.
- The logs, when a task runs with `debug` or the level is `DEBUG`: they then hold what the sources answered.
- The folder of plug-ins. A [plug-in](../glossary.md#plug-in) is code with the server's rights, and everything under
  `/opt/dc` in the image belongs to root so that the server cannot change what it runs.
  [Adding plug-ins](operations.md#adding-plug-ins) tells how plug-ins are added.
- The ports of the browsers and of remote JMX, which have no authentication.
