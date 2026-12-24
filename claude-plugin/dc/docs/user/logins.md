---
title: "Logins"
description: >-
  Log in to a source: a login by requests, an OAuth 2.0 login with each grant and client authentication method, or a
  login from a journey in a browser.
order: 7
---

# Logins

This guide describes how a specification logs in to a source that requires credentials, and what the operator
configures for each login. It is for people who write specifications and run them on a dc server.
[Security](security.md) has where each credential may be sent, [auth 1](../language/auth.md) every keyword of a login,
and [Running a journey](journeys.md) the journey a login can come from.

## Pick your login

A [login](../glossary.md#login) adds to a request the credentials its source requires. There are three types, and the
source determines which one you write. Each links to its section:

| Login | Written | Use it when |
|---|---|---|
| [By requests](#a-login-by-requests) | `auth name { ... }` | the source has its own way to issue a token, such as posting a password |
| [OAuth 2.0](#an-oauth-login) | `auth name oauth { ... }` | the source accepts tokens of an OAuth 2.0 [issuer](../glossary.md#issuer) |
| [From a journey](#a-login-from-a-journey) | `auth name from journey` | the source admits a client only through a login page in a browser |

An `oauth` login has a fourth form, in which a person logs in at the issuer in a browser:
[Interactive login through a journey](#interactive-login-through-a-journey).

## Common behaviour

A specification declares each login once, under a name. A request names the login it uses with one line, `auth name`,
and carries no token itself. That line is allowed in a request function, a feed, a crawl (as its first line), a
request of a journey by requests, a request of another login, and a connector's block. A called function does not
inherit the caller's login: it uses one only when it names one itself. A specification with a login names `auth 1` on
its [uses line](../glossary.md#uses-line).

A login's result is its session: its headers, its cookies, or both. The session is sent only to the origin of the
source's URL and to the origins the login lists with `for`. A request with the login to any other origin fails before
it is sent ([Credential scope](security.md#credential-scope)).

### When a login runs

A login runs before the first request that names it. Every request that names it is then sent with its session.

- **One at a time.** When several requests need the login concurrently, one of them runs it and the others wait.
- **Before it expires.** A session with an expiry is renewed before the next request that uses it, when its remaining
  lifetime is less than a tenth of the total or 30 seconds, whichever is shorter. A one-hour token is renewed after 59
  minutes and 30 seconds.
- **Again on a 401.** When a request that uses the login returns `401`, dc runs the login again and resends the request
  once, outside its attempts. A second `401` fails the request.
- **A failure ends the run.** A failed login fails the request that needed it, and the run, with the message
  `The login 'name' failed` and its cause.
- **A new run logs in again.** Nothing of a login is kept between runs, except a refresh token that the issuer rotates
  ([The refresh token grant](#the-refresh-token-grant)).

A login from a journey, and an interactive login, run once per run and never again.

## A login by requests

A login by requests is for a source with its own method of issuing a token. Its block contains the requests that fetch
the token, then the headers built from it. This fictional specification posts a user name and a password to Acme's API
and reads its invoices with the token it receives:

```dc
specification AcmeInvoices "Acme's invoices, behind a login by requests" {
  uses api 1, auth 1, jq 1
  topic "acme-invoices"
  parameter user     = setting 'acme.user'
  parameter password = secret 'acme.password'

  source "https://api.example.com" {
    header accept = "application/json"
  }

  auth acme {
    post "/session" {
      body form "user=${user}&password=${password}"
      next token = jq '.token'
      expires after jq '.expiresIn' seconds
    }
    header Authorization = "Bearer ${token}"
  }

  feed invoices "/invoices?page=${page}" {
    auth acme
    start page = 1
    items jq '.invoices[]' key jq '.id' {
      store invoice
    }
    next page = jq '.nextPage'
  }
}
```

The specification passes validation. The Acme stand-in has no such login, so this guide shows no run of it.

- **Its requests** run in order, each with its own attempts and `accept`. A login's request carries only its own lines
  and the session of a login it names. It never carries the source's headers or the source's signer. A response of more
  than 1 MiB, decoded, fails the login.
- **Its `next` values** are read from each response. The login's later requests and its headers can use them. No
  function of the specification can.
- **Its headers** are built from the `next` values and the specification's parameters. They are the session.
- **`expires after query seconds`** specifies the lifetime of the headers, counted from the start of the login. Without
  it, they are valid for the whole run, or until a `401`.
- **Its cookies.** A `Set-Cookie` in a response to the login's own requests is added to the session, and is sent only
  where both the cookie's rules and the login's origins allow. The earliest cookie expiry ends the session. dc keeps
  these cookies in memory for the run, and keeps no cookie of any other response.

The user name is a [setting](../glossary.md#setting), read from `data.collector.settings.acme.user`. The password is
a [secret](../glossary.md#secret), read from the secrets provider. The operator binds the secret to the origins it may
be sent to; otherwise dc refuses the run at its start:

```properties
data.collector.credentials.acme.password.origins=https://api.example.com
```

[Secrets in a specification](security.md#secrets-in-a-specification) describes the binding.

### A login that uses another

A login's request may name another login with `auth`. It is then sent with that login's session, and that login runs
first. Here an `oauth` login at Acme's issuer provides the token, and a login by requests exchanges it for an Acme
session:

<!-- fragment -->
```dc
  auth acme oauth {
    issuer "https://login.example.com"
    client id "dc-collector"
    client secret "acme-client-secret"
    grant client credentials
    scope "orders:read"
  }

  auth orders {
    post "/v2/sessions" {
      auth acme
      next session = jq '.session'
      expires after jq '.expiresIn' seconds
    }
    header Session = "${session}"
  }
```

The specification's requests name `auth orders`. When the session expires, `orders` runs again, and it runs `acme`
first if the token has expired too.

A login may never use a login that uses it. Two logins that name each other, `first` with `auth second` and `second`
with `auth first`, are refused when the specification is validated. `just check ring.dc`, for such a specification
whose login `first` starts on line 7, prints:

```
ring.dc: ERROR auth.cycle auth first at ring.dc:7:3: The logins first, second use each other in a cycle: a login may use another, never one that uses it
```

## An oauth login

An `oauth` login is a standard OAuth 2.0 login. The specification names the issuer, the client, the client
authentication method and the grant. dc sends the requests the standards define, and the session is one header that dc
sets, `Authorization: Bearer <token>`. This is the file `examples/compose/acme/acme-orders-oauth.dc`, which reads
Acme's orders from `/v2/orders`, where the API requires a token from `login.example.com`:

```dc
specification AcmeOrdersOAuth "Collect the orders of the Acme API behind its login" {
  uses api 1, auth 1, jq 1
  topic "acme-orders-oauth"

  source "https://api.example.com" {
    header accept = "application/json"
  }

  auth acme oauth {
    issuer "https://login.example.com"
    client id "dc-collector"
    client secret "acme-client-secret"
    grant client credentials
    scope "orders:read"
  }

  feed orders "/v2/orders?page=${page}" {
    auth acme
    start page = 1
    items jq '.orders[]' key jq '.id' {
      store order
    }
    next page = jq '.nextPage'
  }
}
```

| Line | Meaning |
|---|---|
| `issuer` | The issuer identifier. dc finds the token endpoint in the issuer's metadata. |
| `client id` | The client identifier. It is not a secret. |
| `client secret` | The client authentication: a secret in the secrets provider, named here. |
| `grant` | How dc obtains the token: here the client credentials grant. |
| `scope` | The requested scope of the token. |
| `auth acme` | The feed's requests carry the login's token. |

The lines of an `oauth` login appear in groups, in this order: `issuer` and the `client` lines, then `grant`, then
`scope` and related lines, then `bind` and `profile`, then `for`. [auth 1](../language/auth.md#oauth-logins) has every
line.

### Run it

The examples in this guide run against the Acme stand-in
([How the examples were run](getting-started.md#how-the-examples-were-run)). The stand-in's issuer listens on
`http://localhost:9982`, and its metadata names its token endpoint:

```console
$ curl -s "http://localhost:9982/.well-known/oauth-authorization-server"
{
  "issuer": "https://login.example.com",
  "token_endpoint": "https://login.example.com/oauth/token",
  "grant_types_supported": [
    "client_credentials"
  ],
  "token_endpoint_auth_methods_supported": [
    "client_secret_basic"
  ],
  "scopes_supported": [
    "orders:read"
  ]
}
```

Without a token, the API rejects the request for the orders:

```console
$ curl -si "http://localhost:9980/v2/orders?page=1"
HTTP/1.1 401 Unauthorized
Server: nginx
Content-Type: application/json
Content-Length: 26
WWW-Authenticate: Bearer realm="api.example.com"

{"error":"invalid_token"}
```

Start the stack with the topic written as files, then start the task:

```sh
ACME_DUMP_TOPIC=acme-orders-oauth just up acme
```

```console
$ curl -si -X PUT "$DC/tasks" \
       -H "Authorization: Bearer $DC_TOKEN" \
       -H "Content-Type: text/plain; charset=utf-8" \
       --data-binary @examples/compose/acme/acme-orders-oauth.dc
HTTP/1.1 201 Created
Location: /tasks/01a2a562-dfb9-7963-b839-5d9d348e1d83
Content-Length: 0
```

The report of the run, from `GET /health` as in [Getting started](getting-started.md#run-it). dc counts the issuer's
metadata request and the token request among its requests:

```json
{
  "status": "COMPLETED",
  "specificationId": "AcmeOrdersOAuth",
  "started": "2026-12-13T13:00:01.176Z",
  "ended": "2026-12-13T13:00:01.332Z",
  "requests": 5,
  "published": 12
}
```

The stand-in's log ([`examples/compose/acme`](../../assets/acme/README.md#what-each-run-gives) has the
command) shows the metadata and token requests, then the three pages with the token:

```
"GET /.well-known/oauth-authorization-server 200
"POST /oauth/token 200
"GET /v2/orders?page=1 200
"GET /v2/orders?page=2 200
"GET /v2/orders?page=3 200
```

The manifest of each order contains the headers of its request, with the token masked. The `User-Agent`, which includes
dc's version, is omitted here:

```console
$ jq '.[0]."http-info"."request-headers" | del(."User-Agent")' \
    data-collector-server/local/rawdata/dump/acme-orders-oauth/\
A-1001/manifest.json
{
  "accept": "application/json",
  "Accept-Encoding": "gzip, deflate",
  "Authorization": "****"
}
```

### Bind the credential to its issuer

The operator binds each credential of an `oauth` login, by its name, to the issuers it may be sent to. The setup `acme`
binds the client secret to the stand-in's issuer:

```properties
data.collector.credentials.acme-client-secret.issuers=https://login.example.com
```

At the start of a run, before anything is sent, dc refuses the run if a login's credential is not bound to its issuer.
This applies to every `oauth` login the specification declares, whether a request uses it or not. A copy of the
specification with `client secret "unbound-secret"`, run the same way, sends nothing:

```json
{
  "status": "FAILED",
  "specificationId": "AcmeOrdersOAuth",
  "started": "2026-12-13T13:00:07.202Z",
  "ended": "2026-12-13T13:00:07.207Z",
  "requests": 0,
  "published": 0
}
```

The first line of the report's `failure-cause` gives the reason:

```console
$ curl -s -H "Authorization: Bearer $DC_TOKEN" "$DC/health" \
    | jq -r '."worker-history"[0]."failure-cause"' | head -1
io.descoped.dc.api.error.RunFailedException: The login 'acme' is refused: its client secret 'unbound-secret' is not bound to its issuer. The operator binds a credential to the issuers it may go to with data.collector.credentials.unbound-secret.issuers
```

So a specification cannot send a key, a secret or a certificate to an issuer the operator did not name.
[A login's credentials and their issuers](security.md#a-logins-credentials-and-their-issuers) has the rules.

### The issuer's metadata

dc fetches the issuer's metadata once per run, before the first token request. It requests RFC 8414's
`/.well-known/oauth-authorization-server` first, and OpenID Connect's `/.well-known/openid-configuration` only when
that response is `404` or `410`. The metadata's `issuer` must match the specification's exactly, including a final `/`.
The specification never names the token endpoint: dc takes it from the metadata, and it must be `https`. dc follows no
redirect from an issuer.

### Client authentication

The client authenticates in one of four ways. The specification names a credential and never contains it.

| Line | The credential | How dc uses it |
|---|---|---|
| `client secret "name"` | A shared secret in the secrets provider. | Sent as HTTP Basic to the token endpoint, and nowhere else. |
| `client key "name"` | A private key in the secrets provider. | Signs a client assertion (`private_key_jwt`), with its key id. |
| `client certificate "bundle"` | A certificate bundle the server loads. | Signs a client assertion, with its certificates (`x5c`). |
| `client tls "bundle"` | A certificate bundle the server loads. | Presented in mutual TLS to the token endpoint (`tls_client_auth`). |

dc signs with an algorithm that both the key and the issuer support, never `none` or an HMAC. A JWT that dc signs is
valid for 60 seconds and has a new id each time. Its audience is the issuer. An issuer that accepts only the token
endpoint as the audience needs the line `audience token endpoint`. Microsoft Entra ID requires it with a certificate,
as the connector [sharepoint 1](../extensions/sharepoint.md) does.

### The grants

The grant specifies how dc obtains the token.

#### The client credentials grant

`grant client credentials` requests a token for the client itself. The example above uses it with a client secret.
With a key, a token bound to dc and the FAPI 2.0 profile:

<!-- fragment -->
```dc
  auth acme oauth {
    issuer "https://login.example.com"
    client id "dc-collector"
    client key "acme-signing-key"
    grant client credentials
    scope "orders:read"
    bind dpop
    profile fapi 2
  }
```

[Bound tokens](#bound-tokens) and [The FAPI 2.0 profile](#the-fapi-20-profile) explain the last two lines.

#### The JWT bearer grant

`grant jwt bearer` sends a JWT that dc signs with a `client key` or a `client certificate`, which also authenticates
the client. It contains only the claims the grant needs, the `scope`, each `resource`, and each `claim` line:

<!-- fragment -->
```dc
  auth acme oauth {
    issuer "https://login.example.com"
    client id "dc-collector"
    client certificate "acme-certs"
    grant jwt bearer
    scope "orders:read"
    claim tenant = "acme"
  }
```

A client secret or `client tls` cannot sign it, and the specification is refused (`auth.client-proof`). Maskinporten
accepts this grant signed with an enterprise certificate, as the deprecated collector
[FREG](https://github.com/descoped/data-collector-project/blob/master/collectors/freg/README.md) shows.

#### The refresh token grant

`grant refresh token "name"` renews a grant that a person approved earlier, outside dc. The refresh token is stored in
the secrets provider under the name, and is bound to its issuer like any credential:

<!-- fragment -->
```dc
  auth acme oauth {
    issuer "https://login.example.com"
    client id "dc-collector"
    client secret "acme-client-secret"
    grant refresh token "acme-refresh-token"
    scope "orders:read"
  }
```

Many issuers rotate refresh tokens: each response contains a new one, and an issuer that receives a used one again may
revoke the grant. So dc handles a refresh token in four ways:

- **Written back immediately.** dc writes a new refresh token to the secrets provider as soon as the token endpoint
  returns `2xx` with JSON, before the new access token is used. A failed write fails the run.
- **A writable provider.** On the first run of a server that holds the token, dc writes it back once, unchanged. With a
  provider that cannot write, such as `mounted`, dc refuses the run before anything is sent.
- **Retried only when it was not consumed.** A refresh grant is retried only after a `429` or a `503`. No response, or
  another `5xx`, fails the login, since the issuer may have used the token.
- **Used by one task at a time.** A task whose refresh token another running task uses is refused at its start. Servers
  that share a [host state store](../glossary.md#host-state-store) renew under a lock in it.

#### The authorization code grant

`grant authorization code through journey` is an interactive login at the issuer, in the browser of a journey:
[Interactive login through a journey](#interactive-login-through-a-journey).

### Bound tokens

Anyone who holds a bearer token can use it. A bound token works only together with a key that dc holds.

- **`bind dpop`** binds the token with DPoP (RFC 9449). dc generates a key in memory for the run, and every request
  with the session carries a new proof signed with it. The token type must be `DPoP`, and the session's header is
  `Authorization: DPoP <token>`.
- **`bind tls`** binds the token to the client's certificate (RFC 8705). The client authentication is
  `client tls "bundle"`, and the source presents the same bundle, so that the API sees the certificate the token is
  bound to.

<!-- fragment -->
```dc
  source "https://api.example.com" {
    certificate "acme-client-certs"
  }

  auth acme oauth {
    issuer "https://login.example.com"
    client id "dc-collector"
    client tls "acme-client-certs"
    grant client credentials
    scope "orders:read"
    bind tls
  }
```

dc refuses a `bind tls` without `client tls`, or whose source does not present the same bundle (`auth.tls-bundle`).
The DPoP key is never exported, written or logged, and a proof is never shown.

### The FAPI 2.0 profile

`profile fapi 2` declares that the login conforms to the FAPI 2.0 Security Profile. dc enforces it at three points:

1. **At validation of the specification.** The grant is client credentials, refresh token or authorization code
   (`auth.fapi-grant`). The client authenticates with a key, a certificate or mutual TLS (`auth.fapi-client-proof`).
   The token is bound (`auth.fapi-unbound`).
2. **At the start of the run.** The metadata came over TLS 1.2 or 1.3, and the key and the issuer allow `PS256`,
   `ES256` or `EdDSA`.
3. **On every response of the issuer.** It came over TLS 1.2 or 1.3, and an ID token is signed with one of those
   algorithms.

A JWT bearer login is refused under the profile. The profile declares what the specification commits to, and is not an
assessment of the issuer.

### Retries and failures

dc attempts its own requests of an `oauth` login, to the metadata and to the token endpoint, at most 3 times. It
retries one only after a `429`, a `5xx` other than `501`, or no response, within the host's retry budget. Each attempt
signs again. Any other response is final: a `4xx` fails the login with its status and its OAuth `error` code, such as
`400 invalid_grant`. When the issuer's clock differs from dc's by more than 10 seconds, dc logs a warning, since an
issuer may refuse what dc signs.

## A login from a journey

A login from a journey uses the cookies a real browser holds when the steps of a journey in a browser end. The
requests that name the login send them:

<!-- fragment -->
```dc
  auth site from signin {
    for "https://api.example.com"
  }
```

`signin` is a journey in a browser in the same specification. dc reads its cookies for the source's origin and the
`for` origins, once, and closes the browser. The login never runs again in the run: when its session expires, the run
fails with `login.expired`. [A journey in a browser](journeys.md#a-journey-in-a-browser) shows a whole specification
and its run, and what the operator provides for it.

## Interactive login through a journey

`grant authorization code through journey` is an `oauth` login in which a person logs in at the issuer in a journey's
browser, and dc gets the token. dc needs an issuer with pushed authorization requests (RFC 9126) and PKCE (RFC 7636):

```dc
specification AcmeAccount "The orders a person of Acme logs in to" {
  uses api 1, journey 1, auth 1, jq 1, browser 1
  topic "acme-account"

  source "https://api.example.com"

  auth person oauth {
    issuer "https://login.example.com"
    client id "dc-collector"
    client key "acme-signing-key"
    grant authorization code through login
    redirect "https://dc.example.com/callback"
    scope "openid orders:read"
    bind dpop
    profile fapi 2
  }

  journey login {
    fetch with browser(engine = 'chromium')
    wait for redirect up to 5m
    call orders()
  }

  get orders "/v2/orders" {
    auth person
    items jq '.orders[]' key jq '.id' {
      store order
    }
  }
}
```

A run takes five steps:

1. dc pushes the authorization request to the issuer, with its state, nonce, PKCE challenge and client authentication,
   and gets a `request_uri`.
2. The journey's browser opens the issuer's authorization endpoint with the client id and that `request_uri`. The
   journey has no URL.
3. The person logs in. The issuer redirects the browser to the redirect URI with a code.
4. `wait for redirect` intercepts that navigation in the browser, so the code never reaches the redirect URI. dc serves
   nothing there.
5. dc exchanges the code once for the token, validates the ID token, and the journey's calls run with the token.

The operator must allow the origin of the authorization endpoint (`data.collector.journey.allowed-origins`), and the
topic must be encrypted. The person is not available again, so the login runs once per run. A refresh token from the
issuer renews the token. dc holds it in guarded memory for the run and never writes it. Without one, the run ends with
`login.expired` when the token expires.
[The authorization code grant](../language/auth.md#the-authorization-code-grant) describes all the requests.

## Connector logins

A [connector](connectors.md) names the login of its requests with an `auth` line in its block, as a request does, and
a connector keyword may name a second login.
[The connector's logins](connectors.md#the-connectors-logins) has the rules.

## Redaction of login secrets

A login's result, and what it sends to obtain it, never appears in a log, an exception message, the health output, a
manifest or a dry run's response. Every header a login produces, and every header its requests build from a value, is
shown as `****`, as in the manifest above. A dry run runs no login.
[Redaction in logs and responses](security.md#redaction-in-logs-and-responses) has the full list.

## Operator configuration keys

A login needs the operator to set these keys. [Configuration](configuration.md) has every key with its default.

| Key | Contents |
|---|---|
| `credentials.<name>.issuers` | The issuers a client's secret, key, bundle or refresh token may be sent to. |
| `credentials.<name>.origins` | The origins a `secret '...'` may be sent to or typed into. |
| `secrets.*` | The secrets provider of keys, client secrets, refresh tokens and passwords. |
| `certs.directory` | The folder of the certificate bundles, when no secret store holds them. |
| `settings.<name>` | A `setting '<name>'` of a specification, such as a client id. |

Each key starts with `data.collector.`. A login from a journey also needs the keys of a journey's browser
([Operator requirements](journeys.md#operator-requirements)).
