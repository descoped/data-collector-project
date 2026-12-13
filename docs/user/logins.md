---
title: "Logins"
description: "How a specification logs in to a source: by requests, by OAuth 2.0, or in a real browser on a journey."
order: 7
section: Write
---

# Logins

This document tells how a specification logs in to a source that asks for credentials. It covers what a login is and
when dc runs it, a login by requests, a login that uses another, an `oauth` login with its grants, client proofs and
bound tokens, the FAPI 2.0 profile, Maskinporten as a worked example, a login in a real browser on a journey, a crawl
behind such a login, the logins of a connector, and what the operator must configure for each. It is for people who
write and run specifications. The rules of every word are in [auth 1](../language/auth.md) and
[journey 1](../language/journey.md); this document shows how the words are used. What the operator sets is named here
and described in [Security](security.md) (the bindings of credentials) and [Configuration](configuration.md) (every
key).

Each complete example passes `POST /specifications/validate`, and the journey of `examples/compose/journey` was run
end to end. The hosts under `example.org` and `example-bank.no` stand for sources of your own.

## What a login is

A [login](../glossary.md#login) gives a request the credentials its source asks for. A specification declares each
login once, by a name, with `auth name`. What needs it names it with one line, `auth name`, and carries no token of its
own. That line stands in:

- a request function and a feed;
- a crawl, as the first line of its block ([A crawl behind a login in a browser](#a-crawl-behind-a-login-in-a-browser));
- a request of a login, which then uses that login ([A login that uses another](#a-login-that-uses-another));
- a request of a journey by requests ([journey 1](../language/journey.md#a-journey-by-requests));
- the block of a connector, and a connector's own lines that take a login
  ([A login of a connector](#a-login-of-a-connector)).

A function that another calls does not take the caller's login. It uses a login only when it names one itself. A text
with a login names the feature `auth` on its [`uses` line](../glossary.md#uses-line): `uses api 1, auth 1, ...`.

There are three kinds of login.

| Kind | Written | What gives the credentials |
|---|---|---|
| By requests | `auth name { ... }` | Requests the text writes, and the headers it builds from their answers. |
| OAuth 2.0 | `auth name oauth { ... }` | dc itself, by the standard requests to an [issuer](../glossary.md#issuer). |
| From a journey | `auth name from journey` | The cookies a real browser holds after a [journey](../glossary.md#journey). |

What a login gives is its session: its headers, its cookies, or both. The session goes to the origin of the source's
URL and to the origins the login lists with `for`, and nowhere else. A request that names the login and goes to
another origin fails before it is sent. When the text writes the URL whole, `POST /specifications/validate` already
refuses it with `check.not-for-host`.

## When a login runs

A login runs before the first request that names it, once for the run. Every request that names it is then sent with
its session.

- **One at a time.** When many requests need a login at once, one of them runs it and the others wait for that one
  login. A login never runs twice at the same time.
- **Before it ends.** A session that has an end runs again before the next request that uses it when less of its time
  is left than a tenth of it or 30 seconds, whichever is less. A token of an hour is renewed after 59 minutes 30
  seconds, and a token of 3 seconds after 2.7 seconds. A session without an end holds for the run.
- **Again on a 401.** A request that uses a login and is answered `401`, which neither its `accept` nor its
  `retry while` takes and which asks for no DPoP nonce ([Bound tokens](#bound-tokens)), runs the login again and is
  sent once more with the new session. That is not one of its attempts. The requests that got a `401` with the same
  session wait for the one new login. A second `401` fails the request at once. In a crawl the second `401` is the
  answer of that page.
- **A failure ends the run.** A login that fails fails the request that needed it, and the run, with the message
  `The login 'name' failed` and the cause. The request is not sent. Every later request that needs the login fails
  with the same cause, without running it again.
- **A new run logs in anew.** A run that [resumes](../glossary.md#resume) runs its logins again. Nothing of a login is
  kept between runs, except a refresh token that the issuer rotates (see
  [The refresh token grant](#the-refresh-token-grant)).

A login from a journey, and a person's login through a journey, run once and never again in the run. See
[A login in a browser](#a-login-in-a-browser).

## A login by requests

A login by requests is for a source that has no standard grant. Its block holds the requests that get a token, then
the headers that the token gives, then any origins besides the source's that the headers may go to. The specification
of the MOVEit collector, `collectors/moveit/specs/moveit-test-spec.dc`, posts a user name and a password and gets
a token. These are its first lines, its login and the first request that names it:

```dc
specification MOVEIT-TEST "MoveIt Test" {
  uses api 1, auth 1, jq 1
  topic "moveit-test"
  parameter rootFolder = "/Home/moveitapi"
  parameter username   = setting 'moveIt.server.username'
  parameter password   = secret 'moveIt.server.password'

  source "https://moveitapitest.ssb.no"

  auth moveit {
    post "/api/v1/token" {
      body text "grant_type=password&username=${username}&password=${password}"
      next token = jq '.access_token'
      expires after jq '.expires_in' seconds
    }
    header Authorization = "Bearer ${token}"
  }

  get find-root-folder "/api/v1/folders" {
    auth moveit
    call files(folderId = jq '.items[] | select(.path == $rootFolder) | .id' with { rootFolder })
  }
```

Its feed `files` and its request `download` name `auth moveit` too.

- **Its requests** run in order. Each is sent as a request function's is, with its own attempts and its `accept`. A
  request of a login carries its own lines only (its headers, its body, its `signed by`) and the session of a login it
  names. It never carries the source's headers or the source's signer. An answer of more than 1 MiB, decoded, fails
  the login (`response.too-large`).
- **Its `next` values** are read from the answer of each request. The later requests of the login and its headers see
  them. No function of the specification sees them.
- **Its headers** are filled from the `next` values and the specification's parameters when the login has run. They
  are the session.
- **`expires after query seconds`** reads how many seconds the headers hold, counted from the start of the login. Of
  several, the earliest wins. Without one, the headers hold for the run, or until a `401`.
- **Its cookies.** A `Set-Cookie` in an answer to one of the login's own requests, from one of the login's origins,
  joins the session. The later requests of the login, and every request that uses it, carry the cookie where both
  the cookie's own rules (its domain, path, `Secure` and end) and the login's origins allow. The earliest end of a
  cookie ends the session, as `expires` does, and the login runs again before it. The cookies are kept in memory for
  the run only. dc keeps no cookie of any other answer.

The password in this example is a [secret](../glossary.md#secret) (`secret 'moveIt.server.password'`), read from the
secrets provider. The operator binds it to the origins it may be sent to, or the run is refused at its start:

```properties
data.collector.credentials.moveIt.server.password.origins=https://moveitapitest.ssb.no
```

The user name is a [setting](../glossary.md#setting), read from the key
`data.collector.settings.moveIt.server.username`. [Secrets in a specification](security.md#secrets-in-a-specification)
describes the binding, and [Values a specification reads](configuration.md#values-a-specification-reads) the
settings.

## A login that uses another

A request of a login may name another login with `auth`. It is then sent with that login's session, and that login
runs first. The specification `collectors/altinn3/specs/altinn3-test-spec.dc` gets a token from Maskinporten and
exchanges it for a token of Altinn's own. Its collector is deprecated: it is kept for reference and has not been run
against Altinn ([Collectors](../../collectors/README.md)).

```dc
  auth maskinporten oauth {
    issuer "https://test.maskinporten.no/"
    client id setting 'maskinporten.clientId'
    client certificate "ssb-test-certs"
    grant jwt bearer
    scope "altinn:serviceowner/instances.read altinn:serviceowner/instances.write"
    resource "https://tt02.altinn.no/maskinporten-api/"
  }

  auth altinn {
    get "/authentication/api/v1/exchange/maskinporten" {
      auth maskinporten
      header Content-Type = "plain/text"
      next altinnToken = body
    }
    header Authorization = "Bearer ${altinnToken}"
  }
```

Every request of the specification names `auth altinn`. When the Altinn token ends, `altinn` runs again, and it runs
`maskinporten` first when the Maskinporten token has ended too.

A login may use another, but never one that uses it. Logins that use each other in a ring are refused when the text
is checked. This text has two logins that each use the other:

```dc
specification RING "Two logins in a ring" {
  uses api 1, auth 1, jq 1
  topic "ring"

  source "https://api.example.org"

  auth first {
    post "/token" {
      auth second
      next token = jq '.token'
    }
    header Authorization = "Bearer ${token}"
  }

  auth second {
    post "/exchange" {
      auth first
      next token = jq '.token'
    }
    header Authorization = "Bearer ${token}"
  }

  get records "/records" {
    auth first
    items jq '.[]' key jq '.id' {
      store record
    }
  }
}
```

`POST /specifications/validate` answers it with one [diagnostic](../glossary.md#diagnostic):

```http
HTTP/1.1 200 OK
Content-Type: application/json

{
  "valid": false,
  "diagnostics": [
    {
      "severity": "ERROR",
      "code": "auth.cycle",
      "address": "auth first",
      "field": null,
      "range": null,
      "line": 7,
      "column": 3,
      "message": "The logins first, second use each other in a ring: a login may use another, never one that uses it"
    }
  ]
}
```

## An oauth login

An `oauth` login is a standard OAuth 2.0 login. The text names the issuer, the client, how the client proves itself
and the grant. dc makes the requests the standards describe, and the session is one header that dc sets,
`Authorization: Bearer <token>` (or `Authorization: DPoP <token>` with `bind dpop`). The text writes no header for it.

| Line | What it says |
|---|---|
| `issuer value` | The authorization server's issuer identifier: `https://`, a host, an optional port and path. Required. |
| `client id value` | The client's id. Required. It is not a secret. |
| `client certificate`, `client key`, `client secret` or `client tls` | How the client proves itself. Exactly one. |
| `grant ...` | How the token is got: `client credentials`, `jwt bearer`, `refresh token "name"` or `authorization code through journey`. Required. |
| `audience token endpoint` | What dc signs has the token endpoint as its audience, not the issuer, for an issuer that reads that one alone. |
| `redirect value`, `level value` | The redirect URI and the level of a person's login, of the authorization code grant only. |
| `scope value` | The scope the token is asked for, its values separated by spaces. |
| `resource value` | A resource the token is for (RFC 8707). Any number. |
| `claim name = value` | A further claim of a JWT bearer grant, such as `consumer_org`. |
| `bind dpop` or `bind tls` | Binds the token to dc, so that a token that leaks is of no use to others. |
| `profile fapi 2` | Holds the login to the FAPI 2.0 Security Profile. |
| `for value` | An origin besides the source's that the session may go to. |

The lines stand in five groups, in this order: `issuer` and the `client` lines; `grant` and `audience`; `redirect`,
`scope`, `level`, `resource` and `claim`; `bind` and `profile`; then `for`. Within a group the order is free. A line
out of that order is `syntax.out-of-order`. The full rules are in [auth 1](../language/auth.md).

### The issuer's metadata

dc reads the issuer's metadata once for the run, before the first token request. It asks first for RFC 8414's
`/.well-known/oauth-authorization-server`, which goes between the host and the path of the issuer. For the issuer
`https://login.example.org/tenant` that is `https://login.example.org/.well-known/oauth-authorization-server/tenant`.
Only when that answer is `404` or `410` does dc ask for OpenID Connect's `/.well-known/openid-configuration` after
the issuer. Any other failure of the first request fails the login. A redirect is such a failure, since dc follows no
redirect of an issuer.

The `issuer` of the metadata must be the text's exactly, a trailing `/` included, or the login fails. From the
metadata dc takes the `token_endpoint`, which must be `https` and may be on another host than the issuer. The text
never names the token endpoint. A token endpoint on a private or loopback address is refused by the
[address guard](../glossary.md#address-guard) unless the operator allows its address
([The address guard](security.md#the-address-guard)).
The session never goes to the token endpoint's origin unless the login lists it with `for`.

### The client's proof

The client proves itself in one of four ways. The text names a credential by its name and never holds it.

| Line | What the credential is | How it is used |
|---|---|---|
| `client certificate "bundle"` | A certificate bundle the server loads. | Its key signs, and its certificates go with what it signs (`x5c`), with the SHA-256 thumbprint of its own (`x5t#S256`). |
| `client key "name"` | A private key in the secrets provider: a JWK (RSA, EC on P-256 or Ed25519) or PKCS#8, as PEM or DER. | It signs, and its key id goes with what it signs (`kid`). |
| `client secret "name"` | A shared secret in the secrets provider. | It is sent as HTTP Basic to the token endpoint, and nowhere else. |
| `client tls "bundle"` | A certificate bundle the server loads. | It is offered in mutual TLS (RFC 8705 `tls_client_auth`), to the issuer's mTLS endpoint when the metadata names one. |

A certificate or a key signs a client assertion (`private_key_jwt`) or a JWT bearer grant. dc signs with an algorithm
that both the key and the issuer take: `PS256`, `RS256`, `RS384` or `RS512` for an RSA key, `ES256` for an EC key,
`EdDSA` for an Ed25519 key, never `none` or an HMAC. When the issuer's metadata names no algorithms, an RSA key signs
with `RS256`. A JWT that dc signs lives 60 seconds and has a new `jti` each time, so no issuer gets the same one twice.
A client assertion goes with the `client_id` beside it in the form.

Its audience (`aud`) is the issuer, as RFC 7523bis and FAPI 2.0 have it. Some issuers read the token endpoint as the
audience alone, as RFC 7523 first had it, and their documentation says so. For such an issuer the login says
`audience token endpoint`: the `aud` of the client assertion and of a JWT bearer grant is then the `token_endpoint` of
the metadata, and a client assertion is of `typ` `JWT`. A login with a client secret or `client tls` signs nothing and
cannot say it, nor can a login under `profile fapi 2`.

The operator binds each credential, by its name, to the issuers it may go to. At the start of a run, before anything
is sent, a login whose credential is not bound to its issuer refuses the run. That holds for every `oauth` login the
text declares, whether a request uses it or not:

```properties
data.collector.credentials.example-signing-key.issuers=https://login.example.org/tenant
```

The issuer is written as the login writes it, with the values of the task's parameters filled in. So a text cannot send
a key, a secret or a certificate to an issuer the operator did not name. A credential bound to issuers only cannot be
read with `secret '...'`. [A login's credentials and their issuers](security.md#a-logins-credentials-and-their-issuers)
describes the bindings and the secrets provider.

### Attempts and refusals

dc's own requests of an `oauth` login, to the metadata and to the token endpoint, are tried at most 3 times. One is
tried again only after a `429`, a `5xx` other than `501`, or a failure without an answer. It waits for the
`Retry-After` or the back-off of the host, and needs the host's retry budget, as every request does
([Limits per host](concepts.md#limits-per-host)). Each attempt signs its grant or client assertion anew.

Any other answer is final. A redirect fails the login, and so does an answer of more than 1 MiB, decoded
(`response.too-large`). A `4xx` fails it with its status and its OAuth `error` code, such as
`refused it: 400 invalid_grant`. dc logs the status, the code and the `error_description`, with every value the
request sent masked as `****`. The description never reaches the run's failure.

When the `Date` of an issuer's answer is more than 10 seconds off dc's clock, dc logs a warning, once for each login in
a run, since an issuer may refuse what dc signs when the clocks differ. The login goes on.

## The grants

### The client credentials grant

`grant client credentials` (RFC 6749 4.4) asks for a token for the client itself. The token request holds
`grant_type=client_credentials`, the `scope`, each `resource`, and the client's proof: a signed client assertion for a
certificate or a key, HTTP Basic for a client secret, or mutual TLS for `client tls`.

```dc
specification RECORDS "Records behind a FAPI 2.0 issuer" {
  uses api 1, auth 1, jq 1
  topic "records"

  source "https://api.example.org"

  auth api oauth {
    issuer "https://login.example.org/tenant"
    client id setting 'example.clientId'
    client key "example-signing-key"
    grant client credentials
    scope "records:read"
    bind dpop
    profile fapi 2
  }

  feed records "/records?page=${page}" {
    auth api
    start page = 1
    items jq '.records[]' key jq '.id' {
      store record
    }
    next page = jq '.page' + 1
    stop when jq '.page' >= jq '.pages'
  }
}
```

This is the shape HelseID takes. [Bound tokens](#bound-tokens) and [The FAPI 2.0 profile](#the-fapi-20-profile)
explain its last two lines.

Microsoft Entra ID takes the client credentials grant at a tenant's v2.0 endpoint, with a client secret or a
certificate. Its issuer is `https://login.microsoftonline.com/<tenant>/v2.0`, the tenant written as its GUID: the
metadata names that form as the issuer, and dc requires the text's issuer exactly. Its metadata is OpenID Connect's,
which dc reads after RFC 8414's path answers `404`, and its token endpoint is `/<tenant>/oauth2/v2.0/token` on the same
host. With a client secret, the login works as any other. With a certificate, Microsoft's documentation of certificate
credentials asks for the certificate's `x5t#S256` in the header, `typ` `JWT`, and the token endpoint as `aud`, so the
login says `audience token endpoint`:

```dc
  auth entra oauth {
    issuer "https://login.microsoftonline.com/${tenant}/v2.0"
    client id setting 'entra.clientId'
    client certificate "entra-certs"
    grant client credentials
    audience token endpoint
    scope "https://graph.microsoft.com/.default"
  }
```

The task gives the tenant's GUID as the parameter `tenant`, and the operator binds the bundle to the issuer with that
GUID in it (`data.collector.credentials.entra-certs.issuers`). The scope is one resource's `.default`. The token has no
refresh token, and dc asks for a new one before it ends.

### The JWT bearer grant

`grant jwt bearer` (RFC 7523) is the grant Maskinporten takes. The grant is a JWT that dc signs with a
`client certificate` or a `client key`, which is also the client's proof. It holds only the claims Maskinporten
lists: `aud` (the issuer), `iss` (the client id), `iat`, `exp` (60 seconds later), `jti`, `scope`, `resource`, and each
`claim` line of the text. A client secret or mutual TLS cannot sign it, and the text is refused with
`auth.client-proof`. [Maskinporten, a worked example](#maskinporten-a-worked-example) shows it in full.

### The refresh token grant

`grant refresh token "name"` (RFC 6749 6) renews a grant that a person approved earlier, outside dc. The refresh
token is in the secrets provider under the name. It is a credential, bound to its issuers like a key. It is never a
value and never in the text.

```dc
specification ACCOUNTS "Accounts with a refresh token" {
  uses api 1, auth 1, jq 1
  topic "accounts"

  source "https://api.example.org"

  auth api oauth {
    issuer "https://login.example.org/"
    client id "dc-collector"
    client secret "example-client-secret"
    grant refresh token "example-refresh-token"
    scope "accounts:read"
  }

  get accounts "/accounts" {
    auth api
    items jq '.[]' key jq '.id' {
      store account
    }
  }
}
```

Many issuers rotate refresh tokens. Each answer then holds a new refresh token, and the old one is never taken again.
An issuer that sees a used refresh token again may revoke the whole grant. dc handles the refresh token in four ways
because of that.

- **Written back at once.** As soon as the token endpoint answers `2xx` with JSON, before anything else of the answer
  is checked, dc writes a new refresh token to the secrets provider as a new version of the secret. A later renewal, in
  this run or another, reads it from there. When the write fails, the login and the run fail, the new access token is
  never used, and the message names the secret, never a value. The operator then gives the client a new refresh token.
- **A provider that can write.** The first run of a server process that holds a refresh token writes it back once,
  unchanged, to prove that the provider can write it. A provider that cannot, such as `mounted`, refuses the run before
  anything is sent. The role dc runs under needs the right to add a version of the secret.
- **Sent again only when it was not taken.** A refresh grant is tried again only after a `429` or a `503`, and waits at
  most 15 seconds between attempts. A `Retry-After` that asks for longer fails the login. No answer, or another `5xx`,
  fails the login at once, since the issuer may have used the token.
- **Held by one task.** A run holds its refresh tokens for as long as it runs. A task whose refresh token another
  running task of the server uses is refused at its start. Several instances of dc that share a
  [store of host state](../glossary.md#store-of-host-state) take a lock in it before each renewal. The lock's lease
  ends two minutes after it was last renewed, so an instance that stops holds it no longer than that. A renewal that
  waits more than three minutes for the lock, or cannot reach the store, fails the login.

The operator binds both the client's credential and the refresh token to the issuer:

```properties
data.collector.credentials.example-client-secret.issuers=https://login.example.org/
data.collector.credentials.example-refresh-token.issuers=https://login.example.org/
```

### The authorization code grant

`grant authorization code through journey` (RFC 6749 4.1) is a person's login at the issuer, in the browser of a
journey of the specification. It is described in
[A person's login through a journey](#a-persons-login-through-a-journey).

## Bound tokens

A bearer token works for whoever holds it. A bound token works only together with a key that dc holds.

**`bind dpop`** binds the token with DPoP (RFC 9449). dc makes an EC key on P-256 in memory at the login's first run
and keeps it for the run. The key is never exported, written or logged. Every request that carries the session, and
every token request, carries a new proof in the `DPoP` header, signed with `ES256`. A request sent again, after a
`503` or a `401`, gets a new proof too. When the token endpoint or the resource asks for a nonce (`use_dpop_nonce`),
dc keeps the nonce for that origin and sends the request once more with it. That is neither a renewal of the login nor
an attempt. When the issuer's metadata lists `dpop_signing_alg_values_supported` without `ES256`, the login fails
before the token request. The token's type must be `DPoP`. A `Bearer` token in the answer fails the login, since the
issuer did not bind it.

**`bind tls`** binds the token to the client's certificate (RFC 8705). The login's proof is `client tls "bundle"`, and
the source offers the same bundle with `certificate`, so that the resource server sees the certificate the token is
bound to. The issuer's metadata must say `tls_client_certificate_bound_access_tokens` is `true`, or the login fails
before the token request.

```dc
specification LEDGER "A ledger behind certificate-bound tokens" {
  uses api 1, auth 1, jq 1
  topic "ledger"

  source "https://api.example.org" {
    certificate "example-client-certs"
  }

  auth api oauth {
    issuer "https://login.example.org/"
    client id "dc-collector"
    client tls "example-client-certs"
    grant client credentials
    scope "ledger:read"
    bind tls
  }

  get entries "/entries" {
    auth api
    items jq '.entries[]' key jq '.id' {
      store entry
    }
  }
}
```

A text whose `bind tls` has no `client tls`, or whose source does not offer the same bundle, is refused with
`auth.tls-bundle`.

## The FAPI 2.0 profile

`profile fapi 2` says that the login holds to the FAPI 2.0 Security Profile. dc checks that in three places.

1. **When the text is checked.** The grant is `client credentials`, `refresh token` or `authorization code`
   (`auth.fapi-grant`). The client proves itself with a key, a certificate or mutual TLS, never a client secret
   (`auth.fapi-client-proof`). The token is bound with `bind dpop` or `bind tls` (`auth.fapi-unbound`).
2. **At the start of the run**, before anything is signed or sent. The metadata came over TLS 1.2 or 1.3. The key is an
   RSA key of at least 2048 bits, an EC key or Ed25519. dc signs with `PS256`, `ES256` or `EdDSA`, one the issuer
   lists, never `RS256`. Under `bind dpop` the issuer takes `ES256` for proofs. For the authorization code grant the
   issuer offers pushed authorization requests, PKCE with `S256` and the `iss` of RFC 9207.
3. **On every answer of the issuer.** It came over TLS 1.2 or 1.3, and an ID token is signed with `PS256`, `ES256` or
   `EdDSA`.

The HelseID shape of [The client credentials grant](#the-client-credentials-grant) passes. Maskinporten's JWT bearer
grant does not. Here is the FREG login of [the worked example](#maskinporten-a-worked-example) with `profile fapi 2`
added:

```dc
specification FREG "FREG under FAPI 2.0" {
  uses api 1, auth 1, xpath 1
  topic "freg"

  source "https://folkeregisteret-api-konsument.sits.no/folkeregisteret/api/brsv/v1"

  auth maskinporten oauth {
    issuer "https://test.maskinporten.no/"
    client id setting 'ssb.ske.freg.clientId'
    client certificate "ssb-test-certs"
    grant jwt bearer
    scope "folkeregister:deling/svalbardregister"
    profile fapi 2
  }

  get persons "/personer" {
    auth maskinporten
    items xpath '/personer/person' key xpath '/person/id' {
      store person
    }
  }
}
```

`POST /specifications/validate` refuses it twice:

```http
HTTP/1.1 200 OK
Content-Type: application/json

{
  "valid": false,
  "diagnostics": [
    {
      "severity": "ERROR",
      "code": "auth.fapi-grant",
      "address": "auth maskinporten",
      "field": "grant",
      "range": null,
      "line": 11,
      "column": 5,
      "message": "The login maskinporten is under profile fapi 2, which does not allow the grant jwt bearer: client credentials, refresh token or authorization code"
    },
    {
      "severity": "ERROR",
      "code": "auth.fapi-unbound",
      "address": "auth maskinporten",
      "field": "profile",
      "range": null,
      "line": 13,
      "column": 5,
      "message": "The login maskinporten is under profile fapi 2, and its token is not bound: FAPI 2.0 needs bind dpop or bind tls"
    }
  ]
}
```

Such a login is written without `profile fapi 2`. The profile says what the text promises, and is not a judgement of
the issuer.

## Maskinporten, a worked example

Maskinporten, Digdir's issuer for machine-to-machine access to Norwegian public APIs, takes the JWT bearer grant signed
with an enterprise certificate. The specification `collectors/freg/specs/ske-freg-brsv-konsument-test-spec.dc` reads
the events of the Svalbard register in the National Population Register (FREG) with a token from Maskinporten's test
environment. Its collector is deprecated: it is kept for reference, and its tests run it against a simulator of FREG
and Maskinporten only ([Collectors](../../collectors/README.md)).

```dc
specification SKE-FREG-BRSV-KONSUMENT "Collect FREG Svalbard" {
  uses api 1, auth 1, xpath 1, regex 1
  topic "freg-brsv-konsument-test"
  parameter base = "https://folkeregisteret-api-konsument.sits.no"

  source "${base}/folkeregisteret/api/brsv/v1"

  auth maskinporten oauth {
    issuer "https://test.maskinporten.no/"
    client id setting 'ssb.ske.freg.clientId'
    client certificate "ssb-test-certs"
    grant jwt bearer
    scope "folkeregister:deling/svalbardregister folkeregister:deling/offentligmedhjemmel"
  }

  feed events "/hendelser/feed/?seq=${sequence}" {
    auth maskinporten
    header accept = "application/xml"
    start sequence = 1
    items xpath '/feed/entry' key xpath '/entry/content/lagretHendelse/sekvensnummer' {
      store entry
      call person(id = xpath '/entry/content/lagretHendelse/hendelse/folkeregisteridentifikator')
    }
    next sequence = xpath '/feed/link[@rel="next"]/@href' | regex '(?<=[?&]seq=)[^&]*'
  }

  get person(id) "/personer/${id}?part=historikk" {
    auth maskinporten
    header accept = "application/xml"
    store person
  }
}
```

The operator gives the server three things:

- the certificate bundle `ssb-test-certs`, the enterprise certificate and its key, which the server loads from its
  folder of bundles or from a secret store (see [Client certificates](security.md#client-certificates));
- the client id, a setting under `data.collector.settings.`: `data.collector.settings.ssb.ske.freg.clientId`;
- the binding of the bundle to Maskinporten's test issuer, written as the login writes it, trailing `/` included.

```properties
data.collector.settings.ssb.ske.freg.clientId=<the client id Digdir gave>
data.collector.credentials.ssb-test-certs.issuers=https://test.maskinporten.no/
```

A run then goes as the figure shows. The issuer `https://test.maskinporten.no/` has no path, so its metadata is at
`https://test.maskinporten.no/.well-known/oauth-authorization-server`.

```mermaid
sequenceDiagram
    participant dc
    participant MP as Maskinporten
    participant FREG
    dc->>MP: GET /.well-known/oauth-authorization-server
    MP-->>dc: metadata: issuer, token_endpoint
    dc->>MP: POST token_endpoint: grant_type=jwt-bearer, assertion (signed, 60 s)
    MP-->>dc: access_token, expires_in
    dc->>FREG: GET /hendelser/feed/?seq=1, Authorization: Bearer
    FREG-->>dc: 200, a page of events
    dc->>FREG: GET /personer/{id}?part=historikk, Authorization: Bearer
    FREG-->>dc: 200
    Note over dc,MP: before the token ends, or on a 401, dc posts a new assertion
```

The token goes only to the origin of the source, `https://folkeregisteret-api-konsument.sits.no`. The certificate
goes only to Maskinporten's token endpoint. The [Altinn 3 example](#a-login-that-uses-another) adds a login that
exchanges Maskinporten's token for one of Altinn's.

## A login in a browser

Some sites let a client in only through a login page in a browser, perhaps with a person approving the login in an app
such as BankID. A [journey](../glossary.md#journey) is a function that walks such a path in a real browser, step by step
(`go to`, `type`, `click`, `select`, `wait for`), then reads the page the browser ends on. A login from a journey,
`auth name from journey`, takes the cookies the browser holds when the journey's steps in the browser end, and gives
them to the requests that name it.

The example `examples/compose/journey` runs one against a small demo site.
[The examples](../../examples/README.md#a-journey-through-a-browser) tell how to start it.

```dc
specification demo-bank "Log in to the demo site through a browser" {
  uses api 1, journey 1, auth 1, css 1, jq 1, browser 1
  topic "demo-bank"

  source "http://site"
  auth demo from login

  journey login "/login.html" {
    fetch with browser(engine = 'chromium')
    select css '#account' option "savings"
    type css '#password' from secret 'demo.password'
    click css 'button[type=submit]'
    wait for url "/overview.html" up to 30s
    items css '.account' key css '.number' {
      store item
    }
    call transactions()
  }

  get transactions "/transactions.json" {
    auth demo
    items jq '.transactions[]' key jq '.id' {
      store item
    }
  }
}
```

A journey is the first function of its specification, and a specification has one journey at most. The journey's
fetcher is the `browser` fetcher with `engine = 'chromium'`. Lightpanda, the fetcher's default engine, renders pages
for crawls and opens no session. Write the option. Without it, `fetch with browser()` passes
`POST /specifications/validate`, and the run fails when it opens the session. The browser sends its own `User-Agent`
with dc's after it, so a site sees that dc drives it. The rules of each step are in
[journey 1](../language/journey.md).

### What the operator provides

A journey runs only where the operator has set up four things. Without any one of them the run is refused before the
browser opens.

| What | Key | Why |
|---|---|---|
| A Chromium of its own | `data.collector.browser.chromium.endpoints` | The browser of the session. It is used once and ended when the session ends. |
| An egress proxy | `data.collector.browser.chromium.egress-proxy` | The browser's only way out. It allows the listed hosts and refuses loopback, private, link-local and metadata addresses. Without it no session opens. |
| The origins a journey may open | `data.collector.journey.allowed-origins` | The site and its identity providers, separated by commas. dc checks each URL the journey opens or waits for. |
| Encrypted content | `data.collector.content.rawdata.encryption.keys` | A journey that gives a login its session, or types a secret, stores only to an encrypted [topic](../glossary.md#topic) (`journey.not-encrypted`). |

The browser follows its own redirects, as a login through BankID or OpenID Connect needs. dc checks every URL it opens
itself against its address guard, and the [egress proxy](../glossary.md#egress-proxy) holds what the browser reaches
on its own. `examples/compose/journey/conf/application.properties` is a complete setup, and
[A journey's network](security.md#a-journeys-network) shows its keys and tells why the browser's network is closed.
[Chromium behind an egress proxy](operations.md#chromium-behind-an-egress-proxy-for-journeys) tells how to run the
browser and the proxy.

### Typed secrets

A `type` step takes only `from secret '...'`, never a literal, a parameter or a setting. The secret is read from the
secrets provider into guarded memory and handed to the browser without a copy on dc's heap. The operator binds it to
the origins of the pages it may be typed into, with `data.collector.credentials.<name>.origins`; a secret bound to none
refuses the run.

[Secrets](../language/journey.md#secrets) in journey 1 tells how dc checks the page before and after it types, and
what it never reads back or records.

### A login from a journey

`auth name from journey` reads the browser's cookies for the origin of the source and the origins it lists with `for`,
once, when the steps in the browser end. The session is closed after that. The journey must be a journey in a browser;
one by requests is refused (`auth.not-a-journey`). A login whose session also goes to an API on another host lists
that host:

```dc
specification BANK "Accounts of a bank" {
  uses api 1, journey 1, auth 1, css 1, jq 1, browser 1
  topic "bank"

  source "https://www.example-bank.no"

  auth bank from login {
    for "https://api.example-bank.no"
  }

  journey login "/logg-inn" {
    fetch with browser(engine = 'chromium')
    type css '#ssn' from secret 'bank.ssn'
    click css 'button[type=submit]'
    wait for url "/oversikt" up to 2m
    items css '.account' key css '.number' {
      store item
    }
    call transactions()
  }

  get transactions "https://api.example-bank.no/transaksjoner" {
    auth bank
    items jq '.[]' key jq '.id' {
      store item
    }
  }
}
```

The `wait for url ... up to 2m` gives a person two minutes to approve the login in an app. dc never automates an
approval. Past the bound the run fails with `journey.timeout`. A journey that ends with no cookie for the login's
origins fails with `journey.no-session`, before anything reads the source.

The cookies are kept as a login by requests keeps its own: in memory for the run, never stored, never logged, and sent
only where both a cookie's rules and the login's origins allow. A login from a journey is never run again, since a
person may have been needed. When its session ends, because a cookie ends or a request is answered `401`, the request
fails with `login.expired`, and so does the run. A later run, with the person there, runs the journey again and resumes
from the pages committed before.

A [dry run](../glossary.md#dry-run) of a journey is refused, as it would open a browser.

### A crawl behind a login in a browser

A crawl is the only function of its specification, with one exception: a browser journey that logs in for it. The
journey is the specification's start, has no steps on its page, and gives its session to the login the crawl names
(`auth site from signin`, and `auth site` as the crawl's first line). Each run, a resume too, runs the journey first,
and the crawl's requests then carry the session's cookies, to the login's origins only.
[A site behind a login](crawling.md#a-site-behind-a-login) shows such a text, what a run does and what the check does
not see, and [crawl 1](../language/crawl.md#the-rules-of-a-text) has the rules.

## A person's login through a journey

`grant authorization code through journey` is an `oauth` login in which a person logs in at the issuer in the
journey's browser, and dc gets the token. dc uses a pushed authorization request (RFC 9126) and PKCE (RFC 7636), and
needs an issuer that offers both.

```dc
specification PERSON "Records a person logs in to" {
  uses api 1, journey 1, auth 1, jq 1, browser 1
  topic "person-records"

  source "https://api.example.org"

  auth person oauth {
    issuer "https://login.example.org/tenant"
    client id "dc-collector"
    client key "example-signing-key"
    grant authorization code through login
    redirect "https://dc.example.org/callback"
    scope "openid records:read"
    level "high"
    bind dpop
    profile fapi 2
  }

  journey login {
    fetch with browser(engine = 'chromium')
    wait for redirect up to 5m
    call records()
  }

  get records "/records" {
    auth person
    items jq '.records[]' key jq '.id' {
      store record
    }
  }
}
```

The journey has no URL. Its last step in the browser is `wait for redirect`, and its steps on the page are calls
without arguments. It must be a journey in a browser; a journey by requests is refused (`auth.not-a-journey`). The
browser of the journey ends at the issuer's redirect, so no other login goes through the same journey or is from it
(`auth.journey-taken`). A run goes as the figure shows.

```mermaid
sequenceDiagram
    participant dc
    participant Issuer
    participant Browser as Chromium
    dc->>Issuer: POST pushed authorization request (state, nonce, PKCE, client proof)
    Issuer-->>dc: 201, request_uri
    dc->>Browser: open authorization_endpoint?client_id=...&request_uri=...
    Note over Browser,Issuer: the person logs in
    Issuer-->>Browser: redirect to the redirect URI with code, state, iss
    Browser-->>dc: the caught redirect (it never leaves the browser)
    dc->>Issuer: POST token_endpoint: code, code_verifier, client proof
    Issuer-->>dc: access_token, id_token, refresh_token
```

- **Before anything is sent**, the issuer's metadata must name an `authorization_endpoint`, a
  `pushed_authorization_request_endpoint` and PKCE with `S256`, and the authorization endpoint's origin must be in
  `data.collector.journey.allowed-origins`. The topic must be encrypted.
- **The redirect** is caught in the browser before the request leaves it, so the code never reaches the redirect URI.
  dc serves nothing there. Its `state` must be the request's and its `iss` the issuer's. An `error` in it fails the
  login with its code.
- **The code** is exchanged once. It is sent again only after a `429` or a `503`.
- **The ID token**, which `openid` in the scope or a `level` asks for, is checked as OpenID Connect describes: its
  signature by a key of the issuer's `jwks_uri`, its issuer, audience, nonce, times and `acr` (the `level`, exactly).
- **Once in a run.** A person was needed, and is not there again. A refresh token the issuer gives is held in guarded
  memory for the run alone and never written anywhere. It renews the token when the token ends or a request is
  answered `401`. Without one, the login fails with `login.expired` when its token ends, and a later run resumes from
  the pages this run committed.

## A login of a connector

A [connector](connectors.md) is a plug-in's feature that walks one product, such as SharePoint Online with
[`sharepoint 1`](../../plugins/connector-sharepoint/docs/sharepoint.md). Its block names the login of its requests
with an `auth` line, as a request does, and a word of the connector may name a second login in a place it keeps for
one:

```dc
  sharepoint contoso {
    auth entra
    sites all
    site-permissions items with auth sharepoint-rest
  }
```

Both are logins the text declares, here two `oauth` logins at Microsoft Entra ID. The second lists with `for` the
origins it goes to, and goes nowhere else, the source's origin included. A `401` renews the login of that request
alone. [The connector's logins](connectors.md#the-connectors-logins) gives the rules and their codes.

## What a login keeps secret

What a login gives, and what it sends to get it, never reaches a log, an exception message, the health output, a
manifest or a dry run's answer. That covers its `next` values, its headers and cookies, the grant, the client assertion,
the client secret, the refresh token, the DPoP key and its proofs, and the token. Every header a login gives
(`Authorization`, and `DPoP` under `bind dpop`), `Cookie`, `Set-Cookie`, and every header its own requests fill from a
value is masked as `****` wherever a run shows a header. A login writes nothing to the stream.

In a dry run no login runs. A request that uses one is shown with each header of its login as `****`, and names its
login. A dry run of the feed `records` of [The client credentials grant](#the-client-credentials-grant), with
`bind dpop`, answers with this `request`, its `defaultHeaders` left out here:

```json
{
  "method": "GET",
  "url": "https://api.example.org/records?page=1",
  "headers": {
    "Authorization": [
      "****"
    ],
    "DPoP": [
      "****"
    ]
  },
  "auth": "api"
}
```

[Try one page](rest-api.md#try-one-page) describes the dry run.

## What the operator sets

| Key | For | Described in |
|---|---|---|
| `data.collector.credentials.<name>.issuers` | The issuers a client's certificate bundle, key, client secret or refresh token may go to, for every `oauth` login the text declares. | [Security](security.md#a-logins-credentials-and-their-issuers) |
| `data.collector.credentials.<name>.origins` | The origins a `secret '...'` may be sent to or typed into. | [Security](security.md#secrets-in-a-specification) |
| `data.collector.secrets.*` | The secrets provider of keys, client secrets, refresh tokens and typed secrets. | [Security](security.md) |
| `data.collector.certs.directory` | The folder of the certificate bundles of `client certificate`, `client tls` and a source's `certificate`, when no secret store holds them. | [Security](security.md#from-a-folder) |
| `data.collector.ssl-bundle.*` | The secret store of those certificate bundles, when they are not in a folder. | [Security](security.md#client-certificates) |
| `data.collector.settings.<name>` | A `setting '<name>'` of a specification, such as a client id. | [Configuration](configuration.md) |
| `data.collector.http.allowed-addresses` | Private addresses dc may reach, such as an issuer inside the deployment's network. | [Security](security.md) |
| `data.collector.journey.allowed-origins` | The origins a journey's browser may open, separated by commas. | [Security](security.md#a-journeys-network) |
| `data.collector.browser.chromium.endpoints` | The Chromium of a journey. | [Operations](operations.md) |
| `data.collector.browser.chromium.egress-proxy` | The egress proxy of a journey's browser. | [Operations](operations.md) |
| `data.collector.content.rawdata.encryption.keys` | The content key that a journey's topic needs. | [Security](security.md) |

Every key, with its default, is in [Configuration](configuration.md).
