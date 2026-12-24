---
title: "auth 1"
description: "The feature auth: logins by requests, OAuth 2.0 logins and logins from a journey, keyword by keyword."
order: 5
---

# auth 1: logins

<!-- generated about -->
| | |
|---|---|
| Feature | `auth` |
| Version | 1 |
| Kind | domain |
| Uses line | `uses auth 1` |
| Builds on | `api`, `crawl`, `journey` |
| JSON document | [`auth-1.json`](https://github.com/descoped/data-collector-project/blob/master/docs/language/auth-1.json) |
<!-- end generated about -->

This document is the reference of `auth 1`, the [feature](../glossary.md#feature) for
[logins](../glossary.md#login). It describes every block and keyword of `auth`, its rules and its diagnostic codes. It
is for people who write specifications. The guide [Logins](../user/logins.md) shows how to use the keywords, with runs
against the Acme stand-in, and what the operator configures. [Security](../user/security.md#credential-scope)
describes where a login's session and credentials may be sent.

A login supplies a request with the credentials its source requires. A specification declares each login once, with a
name, as a header line. A request or a feed of [`api`](api.md), or a crawl of [`crawl`](crawl.md), references the login
it uses with the line `auth name`. There are three kinds of login:

| Kind | Syntax | Source of the session |
|---|---|---|
| By requests | `auth name { ... }` | Requests the specification declares, the headers built from their responses, and the cookies those responses set. |
| OAuth 2.0 | `auth name oauth { ... }` | dc, through the standard requests to an [issuer](../glossary.md#issuer). The session is `Authorization: Bearer` or `Authorization: DPoP`. |
| From a journey | `auth name from journey` | The cookies in a journey's browser when its browser steps end ([journey 1](journey.md)). |

`auth` builds on `api`, `crawl` and `journey`. The block of a login by requests accepts `api`'s request keywords
(`get`, `post`, `put`, `delete`, `header`, `signed by`, `body`, `part`, `retry`, `accept`, `next`), which `api` still
owns, so a specification with such a login declares `api` too. `auth` adds its line `auth name` to the block of a
request, a feed, a crawl and a request of a journey by requests, and a connector may accept it in its block. A
specification with a login declares the feature on its [`uses` line](../glossary.md#uses-line):
`uses api 1, auth 1, ...`.

## An example

The Acme archive requires its own access token. Acme's issuer returns a token through the JWT bearer grant, the archive
exchanges it for an archive token, and every request to the archive carries the archive token:

```dc
specification AcmeArchive "The records of Acme's archive" {
  uses api 1, auth 1, jq 1
  topic "acme-archive"

  source "https://api.example.com"

  auth acme oauth {
    issuer "https://login.example.com"
    client id setting 'acme.clientId'
    client certificate "acme-certs"
    grant jwt bearer
    scope "archive:read"
    resource "https://api.example.com/"
  }

  auth archive {
    get "/archive/exchange" {
      auth acme
      next archiveToken = body
    }
    header Authorization = "Bearer ${archiveToken}"
  }

  get records "/archive/records" {
    auth archive
    items jq '.records[]' key jq '.id' {
      store record
    }
  }
}
```

The request of `archive` declares `auth acme`, so `acme` runs first and the exchange request carries its token. The
request `records` declares `auth archive`. dc runs a login of this shape against the real services, a Maskinporten
token exchanged for an Altinn token, in the deprecated collector [Altinn 3](https://github.com/descoped/data-collector-project/blob/master/collectors/altinn3/README.md).

## Grammar

The notation is that of [the core's grammar](core.md#grammar). `auth` adds a login to the core's `header`, and the line
`auth name` to `api`'s `request-line` and to `crawl`'s `crawl-line`, where it is the first line of a crawl:

```ebnf
header     = login ;
request-line
           = "auth" name ;
crawl-line = "auth" name ;
login      = "auth" name "{" login-request { login-request } "header" data-name "=" value
             { "header" data-name "=" value } { "for" value } "}"
           | "auth" name "oauth" "{" { oauth-line } "}"
           | "auth" name "from" name [ "{" { "for" value } "}" ] ;
login-request
           = method value "{" { request-line } { login-step } "}" ;
login-step = next | "expires" "after" query "seconds" ;
oauth-line = "issuer" value
           | "client" ( "id" value | "certificate" string | "key" string | "secret" string
                      | "tls" string )
           | "grant" ( "jwt" "bearer" | "client" "credentials" | "refresh" "token" string
                     | "authorization" "code" "through" name )
           | "audience" "token" "endpoint"
           | "redirect" value
           | "scope" value
           | "level" value
           | "resource" value
           | "claim" data-name "=" value
           | "bind" ( "dpop" | "tls" )
           | "profile" "fapi" integer
           | "for" value ;
```

`method`, `request-line`, `next`, `query` and `value` are defined by `api` and the core. In a request of a login, the
`request-line` is one of `api`'s (`header`, `signed by`, `body` or `part`, `retry`, `accept`) or `auth name`, the
login the request uses. A request of a login has no `fetch with`. The identifier after `from` is the name of a
[`journey`](journey.md) journey, and so is the identifier after `through`.

## Syntax rules

- **Line order.** In a login by requests the requests come first, then the headers, then the `for` lines. In each
  request, its lines come before its `next` and `expires` lines. In an `oauth` login, `issuer` and the `client` lines
  come first, then `grant` and `audience`, in either order, then `redirect`, `scope`, `level`, `resource` and `claim`,
  then `bind` and `profile`, then `for`. A line out of order is `syntax.out-of-order`, and parsing continues.
- **A login by requests** has at least one request and at least one `header` (`syntax.missing`). A request of a login
  has at most one `auth` and at most one `expires`.
- **An `oauth` login** has one `issuer` and one `grant` (`syntax.missing`, `syntax.repeated`), one `client id`
  (`auth.missing-line`), and exactly one client authentication line: `client certificate`, `client key`, `client secret`
  or `client tls` (`auth.client-proof`). It has at most one `audience`, `redirect`, `scope`, `level`, `bind` and
  `profile`, and each `claim` name once (`auth.duplicate-claim`). `resource` and `for` may repeat.
- **Grant-specific lines.** A login with the authorization code grant has a `redirect`, and only such a login may have a
  `redirect` or a `level` (`auth.not-for-grant`). Only a login with the JWT bearer grant has `claim` lines
  (`auth.claim-not-here`). Only a login whose client signs, with `client certificate` or `client key`, has
  `audience token endpoint` (`auth.audience-unsigned`), and not under `profile fapi 2` (`auth.audience-fapi`).
- **FAPI version.** The number after `profile fapi` is `2`. Another number is `syntax.expected`.
- **Referencing a login.** A request, a feed, a crawl, a request of a journey by requests and a request of a login
  reference at most one login, with `auth name`. In a crawl it is the first line of the block, and elsewhere it is one
  of the request's lines. The name must be a login of the specification (`check.unknown-auth`). A function that a
  request calls uses a login only when it declares one itself. A connector references its logins as
  [Logins of a connector](#logins-of-a-connector) describes.
- **Method keywords in a login.** In a login by requests, a method keyword followed by a value starts an unnamed
  request of the login: `post "/token" {`.
- **Conformance.** A keyword of `auth` requires `auth 1` on the `uses` line, and a login by requests requires `api`
  there too (`spec.not-in-uses`, at the first such keyword).

The [table of keywords](#keywords) lists, for each keyword, the blocks where it is allowed and how often.

## Logins by requests

A login by requests is for a source that has no standard grant. Its block contains the requests that obtain a token,
then the headers built from the token, then the origins, besides the source's, that those headers may be sent to. This
specification reads Acme's file folders with a token it obtains by posting a user name and a password:

```dc
specification AcmeFiles "Acme's file folders, behind a login by requests" {
  uses api 1, auth 1, jq 1
  topic "acme-files"
  parameter user     = setting 'acme.files.user'
  parameter password = secret 'acme.files.password'

  source "https://files.example.com"

  auth files {
    post "/api/v1/token" {
      body form "grant_type=password&username=${user}&password=${password}"
      next token = jq '.access_token'
      expires after jq '.expires_in' seconds
    }
    header Authorization = "Bearer ${token}"
  }

  get folders "/api/v1/folders" {
    auth files
    items jq '.items[]' key jq '.id' {
      store folder
    }
  }
}
```

- **Its requests** run in order. Each is sent like a request function's request, with its own attempts and its
  `accept`, to the URL it declares, which may be on another host, such as a token endpoint. A request of a login
  carries only its own lines (its headers, its body, its `signed by`) and the session of the login it references with
  `auth`. It never carries the source's headers or the source's signer. Where the request sets none, dc adds its
  `User-Agent`, an `Accept` derived from what its `next`, `expires` and `accept ... when` lines parse, and the
  deployment's `Accept-Language`.
- **Its `next` values** are read from the response to each request. The later requests of the login and its headers
  can reference them, and no function of the specification can. Two `next` lines with the same name in one login are
  `model.duplicate-next`.
- **Its headers** are interpolated from the `next` values and the specification's parameters when the login has run.
  They are the login's session, and every request that references the login carries them.
- **`expires after query seconds`** reads the headers' lifetime in seconds from the response to its request, an
  integer or a decimal number, counted from the start of the login. With several such lines, the earliest expiry
  applies. Without one, or with a lifetime too long to count in milliseconds, the headers are valid for the whole run,
  or until a `401`.
- **A secret it reads** is sent only to an origin the secret is bound to (`data.collector.credentials.<name>.origins`),
  in a request of the login or in one of its headers. The password above is such a secret
  ([Secrets in a specification](../user/security.md#secrets-in-a-specification)).

### Session cookies

A `Set-Cookie` in a response to one of the login's own requests, from one of the login's origins (the source's origin
and its `for` lines), is added to the session. The later requests of the login, and every request that uses it, send
it in `Cookie`, where both the cookie's own rules (RFC 6265) and the login's origins allow:

- only to one of the login's origins;
- only to the host that set it when it has no `Domain`, else to the hosts of its `Domain`, and dc drops a cookie whose
  `Domain` does not include the host that set it;
- only where its `Path` matches, or, without one, under the directory of the request that set it;
- a `Secure` cookie only over `https`;
- never after it has expired, by `Max-Age` or `Expires`.

A cookie with the same name, domain and path replaces the earlier one, and a cookie that expires immediately removes
it. The earliest cookie expiry ends the session, as an `expires` does, and the login runs again before that. The
cookies stay in memory for the run, and are never stored or logged. A request that does not use the login carries none
of them, and dc keeps no cookie from any other response.

When dc follows a redirect of one of the login's own requests, it keeps the `Set-Cookie` of each hop by the same rules,
and each hop carries the cookies that match its URL.

## OAuth logins

`auth name oauth { ... }` is a standard OAuth 2.0 login. The specification declares the issuer, the client, the client
authentication method and the grant, and dc sends the requests the standards describe. `auth 1` has four grants:

- the client credentials grant (RFC 6749 4.4), with any of the client authentication methods;
- the JWT bearer grant (RFC 7523), a JWT that dc signs;
- the refresh token grant (RFC 6749 6), with a refresh token issued earlier with a user's consent;
- the authorization code grant (RFC 6749 4.1), an interactive user login at the issuer in the browser of a journey.

A token may be bound to a key in dc, with DPoP (RFC 9449), or to the client's certificate (RFC 8705), and a login may
conform to the FAPI 2.0 Security Profile.

```dc
specification AcmeRecords "Acme's records, by the client credentials grant" {
  uses api 1, auth 1, jq 1
  topic "acme-records"

  source "https://api.example.com"

  auth acme oauth {
    issuer "https://login.example.com/tenant"
    client id "dc-collector"
    client key "acme-signing-key"
    grant client credentials
    scope "records:read"
    resource "https://api.example.com/"
  }

  get records "/records" {
    auth acme
    items jq '.records[]' key jq '.id' {
      store record
    }
  }
}
```

The lines of an `oauth` login form five groups, in the order of the tables below. The name of a key, a secret or a
certificate bundle is not secret. What it names is secret, and the specification never contains it.

### The issuer and the client

These lines declare the token's issuer and how the client authenticates. A login has `issuer`, `client id` and one of
the four client authentication lines.

| Line | Meaning |
|---|---|
| `issuer value` | The issuer identifier: `https://`, a host, an optional port and path, no query and no fragment. Required, once (`auth.not-an-issuer`). |
| `client id value` | The client id. Required, once. It is not a secret. |
| `client certificate "bundle"` | A certificate bundle whose private key signs, with its certificates sent along (`x5c`, `x5t#S256`). |
| `client key "name"` | A private key in the secrets provider that signs, with its key id sent along (`kid`). |
| `client secret "name"` | A client secret in the secrets provider, sent with HTTP Basic to the token endpoint only. Not with `grant jwt bearer`. |
| `client tls "bundle"` | A certificate bundle presented in mutual TLS (RFC 8705 `tls_client_auth`). Not with `grant jwt bearer`. |

### The grant and the audience

These lines declare how dc obtains the token. A login has one `grant`.

| Line | Meaning |
|---|---|
| `grant client credentials` | The client credentials grant. |
| `grant jwt bearer` | The JWT bearer grant, signed with the `client certificate` or the `client key`. |
| `grant refresh token "name"` | The refresh token grant, with the refresh token stored under the name in the secrets provider. |
| `grant authorization code through name` | An interactive user login at the issuer in the browser of the journey `name`, with a pushed authorization request and PKCE. |
| `audience token endpoint` | The `aud` of the JWTs the login signs is the token endpoint, not the issuer ([The audience](#the-audience)). |

### Grant parameters

These lines declare parameters of the grant and the token. Each is optional.

| Line | Meaning |
|---|---|
| `redirect value` | The client's registered redirect URI. Only for the authorization code grant, which requires it ([The authorization code grant](#the-authorization-code-grant)). |
| `scope value` | The scope, its values separated by spaces: the `scope` claim of a JWT bearer grant, the `scope` parameter of the other grants. |
| `level value` | The authentication level of the user's login, only for the authorization code grant: requested with `acr_values` and required in the ID token's `acr`. |
| `resource value` | A resource the token is for (RFC 8707). Any number. |
| `claim name = value` | An additional claim of a JWT bearer grant. Never `iss`, `aud`, `iat`, `exp`, `jti`, `scope` or `resource` (`auth.reserved-claim`). |

### Binding, profile and origins

These lines declare who can use the token, the profile the login conforms to, and where its session may be sent.

| Line | Meaning |
|---|---|
| `bind dpop` | Binds the token to a key dc generates for the run; every request carries a DPoP proof made with it ([DPoP](#dpop)). |
| `bind tls` | Binds the token to the certificate of `client tls` ([Certificate-bound tokens](#certificate-bound-tokens)). |
| `profile fapi 2` | Requires the login to conform to the FAPI 2.0 Security Profile ([Profile fapi 2](#profile-fapi-2)). |
| `for value` | An origin, besides the source's, that the session may be sent to. Any number. |

### Discovery

dc fetches the issuer's authorization server metadata once per run, before the first token request. It first requests
RFC 8414's `/.well-known/oauth-authorization-server`, which is inserted between the host and the path of the issuer:
for the issuer `https://login.example.com/tenant` it is
`https://login.example.com/.well-known/oauth-authorization-server/tenant`. Only when that response is `404` or `410`
does dc request OpenID Connect discovery's `/.well-known/openid-configuration`, appended to the issuer. Any other
failure of the first request, after its [attempts](#token-requests-and-retries), fails the login, and so does a
redirect, since dc follows no redirect from an issuer.

The `issuer` in the metadata must equal the declared issuer exactly, including a trailing `/`, or the login fails.
From the metadata dc reads:

- `token_endpoint`, an `https` URL, where the token request is sent. The specification never declares it, and it may be
  on another origin than the issuer.
- `mtls_endpoint_aliases.token_endpoint` (RFC 8705), an `https` URL, where the token request of `client tls` is sent
  when the metadata has one.
- `token_endpoint_auth_signing_alg_values_supported`, the algorithms the issuer accepts for the JWTs dc signs
  ([Signed JWTs](#signed-jwts)).
- `dpop_signing_alg_values_supported`, the algorithms the issuer accepts for a DPoP proof ([DPoP](#dpop)).
- `tls_client_certificate_bound_access_tokens`, whether the issuer binds tokens to certificates.
- for the authorization code grant, `authorization_endpoint`, `pushed_authorization_request_endpoint`,
  `code_challenge_methods_supported`, `authorization_response_iss_parameter_supported`,
  `id_token_signing_alg_values_supported` and `jwks_uri`.

The token endpoint and its mTLS alias come from the metadata, so dc's [address guard](../glossary.md#address-guard)
treats them as hosts the specification does not declare. An endpoint on a private, loopback or link-local address is
refused (`address.refused`) unless the operator allows its address with `data.collector.http.allowed-addresses`
([The address guard](../user/security.md#the-address-guard)). The metadata request is sent to the issuer's own host,
which the specification declares, and passes the guard.

### Client authentication

- **`client certificate "bundle"`** names a certificate bundle the server has loaded
  ([Client certificates](../user/security.md#client-certificates)). Its private key signs. The signed JWT carries the
  bundle's certificates in `x5c`, each checked for validity, and the SHA-256 thumbprint of the first in `x5t#S256`
  (RFC 7515 4.1.8), by which an issuer that does not read `x5c` finds the certificate it registered.
- **`client key "name"`** names a private key in the server's secrets provider: a JWK of type `RSA`, `EC` on P-256 or
  `OKP` Ed25519, with its private part, or PKCS#8 as PEM or DER. A shared key (a JWK of type `oct`) is refused, and so
  is an RSA key of fewer than 2048 bits. The key id (`kid`) is the JWK's `kid`, or else the key's JWK thumbprint (RFC
  7638, SHA-256). The key is read into guarded memory when it signs and closed when the signature is made.
- **`client secret "name"`** names a client secret in the secrets provider. It is sent as `Authorization: Basic`, the
  client id and the secret each form-encoded (RFC 6749 2.3.1), to the token endpoint and nowhere else.
- **`client tls "bundle"`** names a certificate bundle the server has loaded. The token request is sent by a dedicated
  HTTP client for the login that presents the bundle in the TLS handshake, to the issuer's mTLS alias when the metadata
  declares one, with `client_id` in the form. The bundle's trust anchors are the ones the issuer's certificate is
  verified against.

### Credentials bound to issuers

The operator binds each credential, by the name the specification uses for it, to the issuers it may be sent to, with
`data.collector.credentials.<name>.issuers`. At the start of a run, before anything is sent, the credential of every
`oauth` login the specification declares, and its refresh token, must be bound to the login's issuer. A login that
fails this check fails the run with a message that names the login and the credential. A login's credential is never a
value: a name bound only to issuers cannot be read with `secret 'name'`.
[A login's credentials and their issuers](../user/security.md#a-logins-credentials-and-their-issuers) has the rules.

### The client credentials grant

The token request is a form with `grant_type=client_credentials`, the `scope` when there is one, each `resource`, and
the client authentication:

| Client authentication | What the request carries |
|---|---|
| `client certificate` | `client_id` and a `client_assertion`, a [signed JWT](#signed-jwts) (`private_key_jwt`, RFC 7523 2.2) |
| `client key` | the same as `client certificate` |
| `client secret` | `Authorization: Basic`, and no client parameter in the form |
| `client tls` | `client_id`, over mutual TLS with the bundle |

With a client assertion, the form has `client_assertion_type=urn:ietf:params:oauth:client-assertion-type:jwt-bearer`.
RFC 7521 4.2 allows the `client_id` beside an assertion, and some issuers require it.

### The JWT bearer grant

The token request is a form with `grant_type=urn:ietf:params:oauth:grant-type:jwt-bearer` and `assertion`, a
[signed JWT](#signed-jwts) of `typ` `JWT` with these claims and no other:

| Claim | Value |
|---|---|
| `aud` | the issuer, one value; the token endpoint with [`audience token endpoint`](#the-audience) |
| `iss` | the client id |
| `iat` | now |
| `exp` | 60 seconds after `iat` |
| `jti` | a new random UUID |
| `scope` | the `scope` line, when there is one |
| `resource` | the `resource` lines: one as a string, more as an array |
| each `claim` | its value, as a string |

The grant itself authenticates the client, and the request carries no other client authentication. The grant is signed,
so the client line is `client certificate` or `client key` (`auth.client-proof`). These are the claims Digdir lists for
Maskinporten, which dc runs against in the deprecated collector [FREG](https://github.com/descoped/data-collector-project/blob/master/collectors/freg/README.md).

<!-- fragment -->
```dc
  auth acme oauth {
    issuer "https://login.example.com"
    client id setting 'acme.clientId'
    client certificate "acme-certs"
    grant jwt bearer
    scope "orders:read"
    claim tenant = "acme"
  }
```

### The refresh token grant

`grant refresh token "name"` names a refresh token in the server's secrets provider, issued to the client earlier with
a user's consent, outside dc. It is a credential, like a key: bound to the issuers it may be sent to
([Credentials bound to issuers](#credentials-bound-to-issuers)), never a value, never in the specification.

<!-- fragment -->
```dc
  auth acme oauth {
    issuer "https://login.example.com"
    client id "dc-collector"
    client key "acme-signing-key"
    grant refresh token "acme-refresh-token"
    scope "orders:read"
    bind dpop
    profile fapi 2
  }
```

- **The request.** A form with `grant_type=refresh_token`, `refresh_token`, the `scope` when there is one and each
  `resource`, with client authentication as for the client credentials grant.
- **Rotation.** An issuer that rotates refresh tokens (RFC 9700 4.14) responds with a new `refresh_token` and never
  accepts the old one again. So as soon as the token endpoint responds `2xx` with JSON, before anything else in the
  response is checked, dc writes a `refresh_token` that differs from the one it sent to the secrets provider, as a new
  version of the secret. Then the rest of the response is validated. A response that fails validation fails the login,
  its access token is sent nowhere, and the new refresh token is kept.
- **A failed write** fails the login and the run, and the new access token is sent nowhere. The message names the
  secret, never a value, and states that the secret contains a used refresh token. The operator then provides the
  client with a new one.
- **Retried only when the token was not consumed.** A refresh grant is retried only after a `429` or a `503`, and waits
  at most 15 seconds between attempts. A `Retry-After` that requires a longer wait fails the login. No response or
  another `5xx` fails the login immediately, since the issuer may have consumed the refresh token.
- **A writable secrets provider.** The first run of a server process that uses a refresh token reads it and writes it
  back as a new version, before anything is sent. A provider that cannot write, such as `mounted`, makes dc refuse the
  run. dc does this once in a server process for each provider and name.
- **One renewal at a time.** A task whose refresh token is in use by another running task of the server is refused at
  its start. dc instances that share a [host state store](../glossary.md#host-state-store) renew a refresh token one at
  a time, under a lock in the store whose lease expires two minutes after its last renewal. The holder renews the lease
  every 40 seconds and checks it before each attempt, and fails the login when it has lost it. A renewal that cannot
  acquire the lock within three minutes, or cannot reach the store, fails the login.

### The authorization code grant

`grant authorization code through name` is an interactive user login at the issuer (RFC 6749 4.1) in the browser of the
journey of that name, with a pushed authorization request (RFC 9126), PKCE (RFC 7636) and the client's `redirect`, which
dc intercepts in the browser. [Interactive login through a
journey](../user/logins.md#interactive-login-through-a-journey) has a whole specification and its steps, and [A login
through a journey](journey.md#a-login-through-a-journey) has the rules for that journey.

<!-- fragment -->
```dc
  auth person oauth {
    issuer "https://login.example.com"
    client id "dc-collector"
    client key "acme-signing-key"
    grant authorization code through login
    redirect "https://dc.example.com/callback"
    scope "openid orders:read"
    level "high"
    bind dpop
    profile fapi 2
  }
```

- **Issuer requirements.** Its metadata declares an `authorization_endpoint` and a
  `pushed_authorization_request_endpoint`, and its `code_challenge_methods_supported` lists `S256`. Under
  `profile fapi 2` its `authorization_response_iss_parameter_supported` is `true`. An issuer that does not meet these
  requirements is refused before anything is sent to it. So is an issuer whose authorization endpoint has an origin
  that `data.collector.journey.allowed-origins` does not list (`journey.origin-not-allowed`).
- **The redirect URI.** `https://`, or `http://` to a loopback host, with a host and no fragment
  (`auth.not-a-redirect`), and no `state`, `code`, `iss` or `error` in its query (`auth.redirect-query`). dc serves
  nothing there.
- **The pushed authorization request.** dc generates a new state, nonce and PKCE code verifier for the login, 32 random
  bytes each in base64url. It posts `response_type=code`, the `client_id`, the `redirect_uri`, the `scope`, the
  `state`, the `nonce`, the `code_challenge` and `code_challenge_method=S256`, `acr_values` for a `level`, and each
  `resource`. They are sent to the pushed authorization request endpoint (its mTLS alias for `client tls`), with client
  authentication, and under `bind dpop` a DPoP proof, which binds the authorization code to dc's key (RFC 9449 10). The
  response must be `201` with a `request_uri` and an `expires_in`.
- **The browser.** The journey opens the issuer's `authorization_endpoint` with only the `client_id` and the
  `request_uri`, and the user logs in there. The journey's last step, `wait for redirect`, waits until the issuer
  redirects the browser to the redirect URI with the request's state, which the session intercepts before the request
  leaves the browser.
- **The redirect.** Its `state` must equal the request's. Its `iss` (RFC 9207) must equal the issuer exactly, and it is
  required when the metadata declares that the issuer sends it, and under `profile fapi 2`. It contains one `code` and
  no `error`. An `error` fails the login with its code, never its description.
- **The token request.** `grant_type=authorization_code`, the `code`, the `redirect_uri` and the `code_verifier`, with
  client authentication and the DPoP proof. It is retried only after a `429` or a `503`, since the code may have been
  consumed. The response is validated as every token response is ([The token](#the-token)).
- **Once per run.** The login needed a user, who is not there again, so it never runs again in the run. A
  `refresh_token` the issuer returns is held in guarded memory only for the run and never written anywhere. It renews
  the access token when the token expires or a request receives a `401`, with a refresh grant retried only after a
  `429` or a `503`. Without a refresh token, the login fails with `login.expired` when its access token expires, and a
  later run [resumes](../glossary.md#resume) from the pages this run committed.

#### The ID token

With `openid` in the scope, or a `level`, the token response must have an `id_token`. An ID token in the response is
validated as OpenID Connect Core 3.1.3.7 and RFC 8725 require:

- **Its signature.** A JWS signed with `RS256`, `RS384`, `RS512`, `PS256`, `PS384`, `PS512`, `ES256`, `ES384`,
  `ES512` or `EdDSA`, under `profile fapi 2` only `PS256`, `ES256` or `EdDSA`, and one that the metadata's
  `id_token_signing_alg_values_supported` lists when it lists any. Never `none` or an HMAC.
- **Its key.** The key in the issuer's `jwks_uri` that its `kid` names. dc fetches the key set once more when no key
  matches. A `jwk`, `jku`, `x5u` or `x5c` in the token is never read.
- **Its claims.** `iss` is the issuer, `aud` contains the client id, and `azp` is the client id when there are several
  audiences or the token has that claim. `exp` is not in the past and `iat` not in the future, each within 10 seconds.
  `nonce` equals the request's, `acr` equals the `level`, `sub` is present, and `at_hash`, when present, matches the
  access token.

A failure names the check, never a claim.

### Signed JWTs

A JWT that dc signs, a JWT bearer grant or a client assertion, has `iat` set to now, `exp` 60 seconds after it, and a
new random UUID as `jti`, so none is ever sent twice. A client assertion (`typ` `client-authentication+jwt`) has `iss`
and `sub`, both the client id, and `aud`, the issuer, one value. Its header has `alg`, `typ`, and `x5c` and `x5t#S256`
for a `client certificate` or `kid` for a `client key`. Each value is interpolated from the specification's parameters,
like every value.

The key determines the algorithm, never `none` and never an HMAC. An RSA key signs with `PS256`, `RS256`, `RS384` or
`RS512`, an EC key on P-256 with `ES256`, and an Ed25519 key with `EdDSA`. A JWK that declares its `alg` signs only with
that algorithm. Of these, dc selects the first, in that order, that the issuer's
`token_endpoint_auth_signing_alg_values_supported` lists.

When the metadata has no such list, an RSA key signs with `RS256`, which every issuer accepts, and a key of another
type with its one algorithm. When the issuer accepts none of the key's algorithms, the login fails before anything is
signed.

### The audience

RFC 7523bis, the revision of RFC 7523 for client authentication, and FAPI 2.0 require the issuer as the only audience
of a JWT the client signs, and dc signs that way by default. RFC 7523 as first published allowed the token endpoint as
the audience, and some issuers still accept only that. No metadata field states which audience an issuer accepts, so
the specification declares it:

<!-- fragment -->
```dc
  auth acme oauth {
    issuer "https://login.example.com/tenant/v2.0"
    client id setting 'acme.clientId'
    client certificate "acme-certs"
    grant client credentials
    audience token endpoint
    scope "https://api.example.com/.default"
  }
```

With `audience token endpoint`, the `aud` of the client assertion and of a JWT bearer grant is the `token_endpoint` of
the issuer's metadata, one value, and a client assertion has `typ` `JWT`, as in RFC 7523. Everything else is the same
as without the line. A login that signs nothing, whose client uses `client secret` or `client tls`, cannot declare it
(`auth.audience-unsigned`), and neither can a login under `profile fapi 2` (`auth.audience-fapi`).

The line applies to every assertion the login signs, including the client assertion of a pushed authorization request.
RFC 9126 only requires a pushed authorization request endpoint to accept the issuer, so check the issuer's
documentation before you use the line with the authorization code grant.

### Token requests and retries

The form is strictly encoded as `application/x-www-form-urlencoded`, each name and value URL-encoded, with `:` as
`%3A`. Besides the grant's parameters, the request sends `Accept: application/json`, dc's `User-Agent`, and
`Accept-Language` when the deployment configures languages. Each attempt at the token endpoint signs a new grant or
client assertion, with a new `jti` and `iat`.

The token request and the metadata request are attempted at most 3 times. A request is retried only after a `429`, a
`5xx` other than `501`, or no response, within the host's retry budget
([Retries and failures](../user/logins.md#retries-and-failures)). The refresh grant and the authorization code
exchange are retried only after a `429` or a `503`. Any other response is final:

- **A redirect** (`3xx`) fails the login. dc follows none and sends the request nowhere else.
- **An error** (`4xx`) fails the login with its status code and its OAuth `error` code, such as
  `refused it: 400 invalid_grant`. dc logs the status code, the error code and the `error_description`, with every
  value the request sent masked as `****`. The description never appears in the run's failure.

When all attempts are used up, the login has failed for the rest of the run.

### The token

The token response is a JSON object whose `token_type` is `Bearer` (in any case), or `DPoP` under `bind dpop`, and
whose `access_token` is not empty. `expires_in`, when present, is the token's lifetime in seconds from the start of
the login. The login's session is one header that dc sets, `Authorization: Bearer <the token>`, or
`Authorization: DPoP <the token>` with a proof under `bind dpop`. The specification declares no header for it, and dc
never decodes the token. A token of a different type than the login requires fails the login: under `bind dpop`, a
`Bearer` token is one the issuer did not bind, and dc sends it nowhere.

### DPoP

`bind dpop` binds the token to a key in dc (RFC 9449), so a leaked token is useless without the key.

- **The key.** An EC key on P-256, generated in memory at the login's first run and used for every renewal in the run.
  It is never exported, written, stored or logged. A proof is signed with `ES256`. Under `profile fapi 2`, or when the
  metadata lists `dpop_signing_alg_values_supported`, the issuer must accept `ES256`, or the login fails before
  anything is sent.
- **A proof for every request and every attempt.** Each request that carries the session, and each token request, has a
  new proof in the `DPoP` header. It is a JWT of `typ` `dpop+jwt`, whose header contains the public key (`jwk`). Its
  claims are a new random `jti`, `iat` set to now, `htm` the method, `htu` the URL without its query and fragment,
  `ath` the SHA-256 of the access token for a request to a resource, and `nonce` when the origin provided one. A
  retried request, after a `503` or a `401`, carries a new proof.
- **Nonces.** A server may require its own nonce in the proofs (RFC 9449 8 and 9). The token endpoint responds `400`
  with `error` `use_dpop_nonce` and the nonce in `DPoP-Nonce`, and a resource responds `401` with `use_dpop_nonce` in
  `WWW-Authenticate` and the nonce. dc stores the nonce for that origin and retries the request once, with a new proof
  that contains it. That counts neither as a renewal of the login nor as an attempt. A `DPoP-Nonce` on any other
  response replaces the nonce for its origin.
- **Where it is sent.** The token and its proof are sent only where the session is sent, and the token request's proof
  only to the token endpoint.

### Certificate-bound tokens

`bind tls` binds the token to the client's certificate (RFC 8705 3). The login's client line is `client tls "bundle"`,
and the source presents the same bundle with `certificate`, so that the resource server sees the certificate the token
is bound to. A specification that does not is refused with `auth.tls-bundle`. The issuer's metadata must declare
`tls_client_certificate_bound_access_tokens` as `true`, or the login fails before the token request. The token type is
`Bearer`.

```dc
specification AcmeLedger "Acme's ledger, behind certificate-bound tokens" {
  uses api 1, auth 1, jq 1
  topic "acme-ledger"

  source "https://api.example.com" {
    certificate "acme-client-certs"
  }

  auth acme oauth {
    issuer "https://login.example.com"
    client id "dc-collector"
    client tls "acme-client-certs"
    grant client credentials
    scope "ledger:read"
    bind tls
    for "https://files.example.com"
  }

  get entries "/ledger/entries" {
    auth acme
    items jq '.entries[]' key jq '.id' {
      store entry
    }
  }
}
```

### Profile fapi 2

`profile fapi 2` requires the login to conform to the FAPI 2.0 Security Profile. dc enforces it at three stages.

1. **At validation of the specification.** The grant is `client credentials`, `refresh token` or `authorization code`,
   never `jwt bearer` (`auth.fapi-grant`). The client authenticates with `client key`, `client certificate` or
   `client tls`, never a client secret (`auth.fapi-client-proof`). The token is bound with `bind dpop` or `bind tls`
   (`auth.fapi-unbound`). The JWTs dc signs have the issuer as their audience, never `audience token endpoint`
   (`auth.audience-fapi`).
2. **At the start of the run**, before anything is signed or sent. The metadata was received over TLS 1.2 or 1.3. The
   client's key is an RSA key of 2048 bits or more, an EC key, or Ed25519. dc signs with `PS256`, `ES256` or `EdDSA`,
   one that the issuer's `token_endpoint_auth_signing_alg_values_supported` lists, and never `RS256`. Under `bind dpop`
   the issuer accepts `ES256` for proofs, and under `bind tls` it binds tokens to certificates. For the authorization
   code grant the issuer supports pushed authorization requests, PKCE with `S256` and the `iss` of RFC 9207.
3. **On every response from the issuer**: the metadata, the pushed authorization request endpoint, the token endpoint
   and the `jwks_uri`. Each was received over TLS 1.2 or 1.3, and an ID token is signed with `PS256`, `ES256` or
   `EdDSA`.

A login with `client key`, `grant client credentials` and `bind dpop` passes. A JWT bearer grant, or a client secret
with an unbound token, does not, and such a login is written without `profile fapi 2`. The profile declares what the
specification guarantees, and nothing about the issuer.

### The issuer's clock

A JWT that dc signs has `iat` and `exp` from dc's clock, and an issuer rejects a grant from a clock that differs too
much from its own. When the `Date` of a response from the issuer's metadata URL or token endpoint differs from dc's
clock by more than 10 seconds, dc logs a warning once per run, with the login's name and the number of seconds. The
login continues.

## Logins from a journey

`auth name from journey` takes its session from the browser of a journey: the browser's cookies for the source's
origin, and for the origins the login lists with `for`, when the journey's browser steps end. Its block is optional
and contains only `for` lines. The login runs once and never again in the run (`login.expired`), requires an encrypted
topic, and fails the run with `journey.no-session` when the browser has no cookie for its origins.
[A login from a journey](journey.md#a-login-from-a-journey) has its rules, and
[A journey in a browser](../user/journeys.md#a-journey-in-a-browser) has a whole specification and its run.

## Logins of a connector

A [connector](README.md#connectors), a plug-in's feature that walks one product, accepts the line `auth name` in its
block, as a crawl does. That is the block's login, whose session is sent to the origin of the source's URL and to the
origins the login lists with `for`. A keyword of a connector may also have a slot of the kind `login`
([Slots](#slots)), which references another login, as in the line
`pages with auth reader at "https://pages.example.com"`. A connector with such a slot builds on `auth`, so its
specification declares `auth 1` on its uses line.

- **The block's login** is a login of the specification (`check.unknown-auth`, at the field `login` of the
  connector's address).
- **A login in a slot** is a login of the specification (`connector.unknown-login`). A login in a slot other than the
  block's login lists its origins with `for` (`connector.login-origins`). It is sent only to those origins, never to the
  source's origin, whose credential is the block's login.
- **In a run** each request of the connector uses the login it names, and is sent only to the origins that login is
  for (`connector.origin`). A `401` runs that login again, and no other. A request that names a login that the block
  references neither in its `auth` line nor in a slot fails the run (`connector.login`).

[The connector's logins](../user/connectors.md#the-connectors-logins) shows a whole specification.

## A login that uses another

A request of a login may reference another login with `auth`. The request is then sent with that login's session, and
that login runs first, as in the token exchange in [the example](#an-example). A login may use another, but never one
that uses it: a cycle of logins, including a login that uses itself, is refused with `auth.cycle`, at the first login
in the cycle. [A login that uses another](../user/logins.md#a-login-that-uses-another) shows the diagnostic.

## When a login runs, and renewal

A login runs before the first request that uses it, once per run, and never concurrently with itself. It runs again
before its session expires, when the remaining lifetime is less than a tenth of the lifetime or 30 seconds, whichever
is less, and again on a `401`. [When a login runs](../user/logins.md#when-a-login-runs) describes this from the user's
side. The full rules:

- **The lifetime** comes from `expires`, from `expires_in`, or from the earliest cookie expiry of a login. A token with
  a lifetime of 3 seconds is renewed after 2.7 seconds.
- **A `401`** response to a request that uses the login, which neither `accept` nor `retry while` matches and which
  requires no DPoP nonce, runs the login again. The request is retried once with the new session, not counted as one of
  its attempts, and requests that received a `401` with the same session wait for the same new login. A second `401`
  fails the request immediately.
- **A run that resumes** runs its logins again.
- **An interactive login runs once.** A login with the authorization code grant runs when the browser steps of its
  journey end, and a login from a journey takes its session then. Neither runs again: the first renews with its refresh
  token, and both fail with `login.expired`.
- **A failed login fails the run** with `The login 'name' failed` and its cause, and the request that needed it is not
  sent. Every later request that needs it fails with the same cause, without running it again.

A login fails when its requests fail after their attempts, or when the metadata cannot be fetched or declares another
issuer. It fails when its credential is not bound to its issuer, or when the token endpoint refuses, redirects or fails
every attempt. It fails when the token type is not the one the login requires, or when a rotated refresh token cannot be
written. It fails when a `bind` or `profile fapi 2` check fails, when one of its queries or headers fails, or when a
renewal fails.

## Variable scope and secrets

- **Variable scope.** A login can reference the specification's parameters, never a name of the request that uses it.
  A request of a login by requests can reference the `next` values of the requests before it. A `next` and an
  `expires` can reference those read before them in their own request, and the headers can reference all of them. A
  `next` of a login is visible only inside it.
- **Its values are secret.** What a login returns and what it sends to obtain it never appear in a log, an exception
  message, the health output, a manifest or a dry run's response. Every header a login provides, `Cookie`, `Set-Cookie`,
  and every header its own requests interpolate from a template, a setting, a secret or a call, is shown as `****`
  ([Redaction in logs and responses](../user/security.md#redaction-in-logs-and-responses)). A login writes
  nothing to the stream.
- **In a [dry run](../glossary.md#dry-run)** no login runs. A request that uses a login names it and shows each of the
  login's headers as `****`, and `DPoP` as `DPoP: ****`, with no proof generated.

## Session origins

A login's session is sent to the origin of the source's URL and to each origin its `for` lines declare, and nowhere
else. A request that references the login and targets another origin fails before it is sent. When the specification
writes the request's URL in full, validation rejects it with `check.not-for-host`. A crawl's login is sent to the same
origins, for every request of the crawl, including `robots.txt` and sitemaps:

```dc
specification AcmeIntranet "Acme's intranet, behind a login" {
  uses api 1, crawl 1, auth 1
  topic "acme-intranet"

  source "https://www.example.com"

  auth site oauth {
    issuer "https://login.example.com"
    client id "dc-crawler"
    client secret "acme-crawler-secret"
    grant client credentials
  }

  crawl pages "/" {
    auth site
    within "/"
    follow links to depth 2
    keep html
  }
}
```

An `oauth` login's own requests are sent to the URLs the issuer's metadata declares, which must be `https`. The
metadata request is sent to the issuer's host with nothing of the client's. The token request is sent to the token
endpoint the metadata declares, and an assertion's `aud` binds it to the issuer, or to that token endpoint with
`audience token endpoint`. The session is sent to the token endpoint's origin only when the login lists it with `for`.
[Credential scope](../user/security.md#credential-scope) has the rules for every credential, including
redirects.

## Checks on the model

dc validates the logins of a specification with the checks of [`api`](api.md), which validate a request of a login as
a request function's request, and these:

- a request, a feed, a crawl, a request of a journey by requests, a request of a login or a connector that references a
  login the specification does not declare (`check.unknown-auth`), or whose URL, as written in the specification,
  targets an origin its login is not for (`check.not-for-host`);
- a `for` line written in full that is not an origin (`check.not-an-origin`);
- a cycle of logins (`auth.cycle`, at the first login in the cycle);
- a login from or through a name that is not a journey in a browser of the specification (`auth.not-a-journey`), and
  a journey that a login with the authorization code grant goes through and that another login goes through or is from
  (`auth.journey-taken`);
- a redirect URI written in full that dc cannot intercept (`auth.not-a-redirect`), and one whose query names `state`,
  `code`, `iss` or `error`, which the issuer's response adds (`auth.redirect-query`);
- a `claim` that dc sets itself, or `scope` or `resource` (`auth.reserved-claim`);
- a JWT bearer grant whose client line is `client secret` or `client tls`, which cannot sign it (`auth.client-proof`);
- an issuer written in full that is not an issuer identifier (`auth.not-an-issuer`);
- `bind tls` whose client line is not `client tls`, or whose bundle the source's `certificate` does not name
  (`auth.tls-bundle`);
- `audience token endpoint` in a login whose client line is `client secret` or `client tls`, which signs nothing
  (`auth.audience-unsigned`);
- under `profile fapi 2`, a grant FAPI 2.0 does not allow (`auth.fapi-grant`), a client secret
  (`auth.fapi-client-proof`), no `bind` (`auth.fapi-unbound`), or `audience token endpoint` (`auth.audience-fapi`);
- a login in a slot of a connector that the specification does not declare (`connector.unknown-login`), or that is not
  the block's login and lists no origin with `for` (`connector.login-origins`).

Parsing the specification into the model reports what the model cannot represent, before these checks:
`auth.missing-line`, `auth.client-proof` for no client authentication line or two, `auth.duplicate-claim` and
`auth.not-for-grant`.

This specification signs a JWT bearer grant with a client secret, sets the claim `iss` itself, and sends its login to a
host that is not the source's:

<!-- mistake: check.not-for-host, auth.reserved-claim, auth.client-proof -->
```dc
specification AcmeWrong "Mistakes of an oauth login" {
  uses api 1, auth 1, jq 1
  topic "acme-wrong"

  source "https://api.example.com"

  auth acme oauth {
    issuer "https://login.example.com"
    client id "dc-collector"
    client secret "acme-client-secret"
    grant jwt bearer
    claim iss = "someone"
  }

  get records "https://api.example.org/records" {
    auth acme
    items jq '.[]' key jq '.id' {
      store record
    }
  }
}
```

`just check acme-wrong.dc` prints each error with its code, the address of what it concerns, and its line and column.
`POST /specifications/validate` returns the same diagnostics as JSON
([The diagnostic object](../user/rest-api.md#the-diagnostic-object)):

```
acme-wrong.dc: ERROR check.not-for-host records (url) at acme-wrong.dc:15:15: The login acme is not for the host of the request records: a login's headers go to the origin of the source's URL and to the origins it lists with for, and this URL goes to another
acme-wrong.dc: ERROR auth.reserved-claim auth acme:claims[iss] at acme-wrong.dc:12:5: The login acme has the claim iss, which dc sets itself in the grant it signs
acme-wrong.dc: ERROR auth.client-proof auth acme:client at acme-wrong.dc:10:5: The login acme has the JWT bearer grant, which is signed, and its client proves itself with secret: a JWT bearer grant needs client certificate or client key
```

A login's diagnostics have the address `auth name`, with a part after `:` for a line of it: `auth acme:client`,
`auth acme:claims[iss]`, `auth site:origins[0]` for its first `for` line.

## Blocks and keywords

The tables below are generated from the tables the parser uses, like the JSON document of `auth`.

### Blocks

<!-- generated blocks -->
| Block | Description | Lines, in order | Requires at least one |
|---|---|---|---|
| `auth` | A login by requests: its requests, at least one, then the headers it adds, then the additional origins, besides the source's, that those headers may be sent to. | the requests, then the headers, then the origins | a request |
| `auth-request` | The lines of a login request, including the login it uses, then the values it reads and when its headers expire. | the request lines, then the next and expires lines |  |
| `oauth` | A standard OAuth 2.0 login: the issuer and the client, the grant and the audience of the JWTs it signs, what the grant requests, how its token is sender-constrained and the profile it complies with, then the additional origins, besides the source's, that its session may be sent to. | the issuer and the client, then the grant and the audience, then what the grant requests, then the binding and the profile, then the origins |  |
| `auth-from` | The additional origins, besides the source's, whose cookies from the journey's session the login takes and to which its session may be sent. | the origins |  |
<!-- end generated blocks -->

### Slots

In addition to [the core's](core.md#slots) and [api's](api.md#slots):

<!-- generated slots -->
| Slot | Value |
|---|---|
| `login` | The name of a login the specification declares, in a connector keyword that specifies the login's purpose: the connector's requests for that purpose send its session, where they target the origin of the source's URL or an origin the login lists. |
<!-- end generated slots -->

### Keywords

<!-- generated words -->
| Keyword | Block | Syntax | Rules | Meaning |
|---|---|---|---|---|
| `auth` | `specification`, the headers | `"auth" name ( "{" auth-block "}" \| "oauth" "{" oauth-block "}" \| "from" name [ "{" auth-from-block "}" ] )` |  | A login, of one of three kinds. A login by requests is a block of requests that obtain a token, and the headers that carry it, with the cookies its own responses set. oauth is a standard OAuth 2.0 login: dc obtains its access token and sends it as Authorization: Bearer, or as DPoP with a new proof for each request, through a grant dc performs without a person or through a person's interactive login in a journey's browser. from takes the session of a journey: the cookies the journey's browser holds when its browser steps end, read once and stored as a login by requests stores its own. The session is sent only to the origin of the source's URL and to the origins the login lists. |
| `auth` | `request`, the request lines | `"auth" name` | once | The login whose session the request sends; the request must target the origin of the source's URL or an origin the login lists. |
| `auth` | `feed`, the request lines | `"auth" name` | once | The login whose session the request sends; the request must target the origin of the source's URL or an origin the login lists. |
| `auth` | `journey-request`, the request lines | `"auth" name` | once | The login whose session this journey request sends; the request must target the origin of the source's URL or an origin the login lists. |
| `auth` | `crawl`, the login | `"auth" name` | once | The login whose session every request of the crawl sends, including robots.txt and sitemap requests, where the request targets the origin of the source's URL or an origin the login lists. |
| `for` | `auth`, the origins | `"for" value` |  | An additional origin, besides the source's, that the login's session may be sent to; a request that names the login and targets any other origin fails before it is sent. |
| `auth` | `auth-request`, the request lines | `"auth" name` | once | The login whose session this login request sends. A login may use another login, but never one that uses it; the request must target the origin of the source's URL or an origin that login lists. |
| `expires` | `auth-request`, the next and expires lines | `"expires" "after" query "seconds"` | once | The lifetime of the login's headers, read from the response; dc runs the login again to renew them shortly before they expire. |
| `issuer` | `oauth`, the issuer and the client | `"issuer" value` | required; once | The authorization server. dc reads its metadata (RFC 8414, otherwise OpenID Connect discovery), requires the issuer in the metadata to equal this one exactly, and takes the token endpoint from the metadata. |
| `client` | `oauth`, the issuer and the client | `"client" ( "id" value \| "certificate" string \| "key" string \| "secret" string \| "tls" string )` |  | The client: its id, required and specified once, and one client authentication method. certificate: the key of the bundle signs, and the signed JWT carries the bundle's certificates (x5c) and the SHA-256 thumbprint of its certificate (x5t#S256). key: a private key signs, and the signed JWT carries its key id (kid). secret: a shared secret, sent with HTTP Basic authentication to the token endpoint only. tls: mutual TLS with the bundle at the issuer's endpoints. The operator binds each credential to the issuers it may be sent to. |
| `grant` | `oauth`, the grant and the audience | `"grant" ( "jwt" "bearer" \| "client" "credentials" \| "refresh" "token" string \| "authorization" "code" "through" name )` | required; once | The grant through which the login obtains its access token. jwt bearer: the JWT bearer grant of RFC 7523. dc signs a JWT with the client's key or certificate and posts it as the grant, with only iss (the client id), aud (the issuer, or the token endpoint with audience token endpoint), iat, exp (60 seconds after iat), jti, scope, resource and the claim lines. client credentials: the grant of RFC 6749 4.4. The client authenticates as its client line specifies: a signed client assertion (private\_key\_jwt, with the client id beside it) for key and certificate, HTTP Basic for secret, mutual TLS for tls. refresh token: the grant of RFC 6749 6 with the refresh token that the worker's secrets provider stores under the name. The client authenticates as for client credentials, and dc writes a rotated refresh token back before it uses the new access token. authorization code: the grant of RFC 6749 4.1 with a pushed authorization request (RFC 9126) and PKCE (RFC 7636). A person logs in at the issuer in the journey's browser. dc intercepts the issuer's redirect before it leaves the browser, verifies its state and iss (RFC 9207), exchanges the code with the client authentication of client credentials, and verifies the ID token. This grant runs at most once in a run, and dc keeps a refresh token it returns in guarded memory for that run only. |
| `audience` | `oauth`, the grant and the audience | `"audience" "token" "endpoint"` | once | Sets the audience (aud) of the JWTs the login signs, its client assertion and its JWT bearer grant, to the token endpoint in the issuer's metadata, as in RFC 7523 3, instead of the issuer, as in RFC 7523bis and FAPI 2.0. A client assertion then has the typ JWT instead of client-authentication+jwt. Use it only for an issuer that requires that audience: no metadata states which audience an issuer expects. |
| `redirect` | `oauth`, what the grant requests | `"redirect" value` | once | The client's redirect URI, allowed only with the authorization code grant, which requires it. The issuer redirects the person's browser there with the code, and dc intercepts that navigation in the journey's browser before it leaves the browser; dc serves nothing at that URI. |
| `scope` | `oauth`, what the grant requests | `"scope" value` | once | The scope the login requests: the scope claim of a JWT bearer grant, the scope parameter of the other grants. With openid, an authorization code grant requires an ID token. |
| `level` | `oauth`, what the grant requests | `"level" value` | once | The assurance level of the person's login, allowed only with the authorization code grant: dc requests it (acr\_values) and requires exactly that value in the ID token (acr). |
| `resource` | `oauth`, what the grant requests | `"resource" value` |  | A resource the token is for (RFC 8707): the resource claim of a JWT bearer grant, a resource parameter of a client credentials grant. |
| `claim` | `oauth`, what the grant requests | `"claim" data-name "=" value` |  | An additional claim of a JWT bearer grant, such as consumer\_org; never a claim dc sets, nor scope or resource. |
| `bind` | `oauth`, the binding and the profile | `"bind" ( "dpop" \| "tls" )` | once | Sender-constrains the access token to dc, so that a stolen token cannot be used. dpop: DPoP (RFC 9449). dc generates a key in memory for the run and signs a new proof for every request and every attempt, and sends the token as Authorization: DPoP. tls: certificate-bound access tokens (RFC 8705), bound to the certificate of client tls, which the source's certificate must also present to the resource server. |
| `profile` | `oauth`, the binding and the profile | `"profile" "fapi" number` | once | The login must comply with the FAPI 2.0 Security Profile: the grant client credentials, refresh token or authorization code (whose issuer must support PAR, PKCE with S256 and the iss of RFC 9207), client authentication with a key, a certificate or mutual TLS, a sender-constrained token, and only PS256, ES256 or EdDSA, for what dc signs and for an ID token. dc validates the specification before the run, the issuer's metadata and the key when the run starts, and every response. |
| `for` | `oauth`, the origins | `"for" value` |  | An additional origin, besides the source's, that the login's session may be sent to; a request that names the login and targets any other origin fails before it is sent. |
| `for` | `auth-from`, the origins | `"for" value` |  | An additional origin, besides the source's, whose cookies from the journey's session the login takes and to which its session may be sent; a request that names the login and targets any other origin fails before it is sent. |
<!-- end generated words -->

### Keywords taken from api

<!-- generated takes -->
| Keyword | Feature | Block | Syntax | Rules | Meaning |
|---|---|---|---|---|---|
| `get` | `api` | `auth`, the requests | `"get" value "{" auth-request-block "}"` |  | A request of the login, sent in order with the other login requests; it has no name. |
| `post` | `api` | `auth`, the requests | `"post" value "{" auth-request-block "}"` |  | A request of the login, sent in order with the other login requests; it has no name. |
| `put` | `api` | `auth`, the requests | `"put" value "{" auth-request-block "}"` |  | A request of the login, sent in order with the other login requests; it has no name. |
| `delete` | `api` | `auth`, the requests | `"delete" value "{" auth-request-block "}"` |  | A request of the login, sent in order with the other login requests; it has no name. |
| `header` | `api` | `auth`, the headers | `"header" data-name "=" value` | required | A header the login adds to every request that names it. |
| `header` | `api` | `auth-request`, the request lines | `"header" data-name "=" value` |  | A request header. |
| `signed` | `api` | `auth-request`, the request lines | `"signed" "by" name "." signer "(" [ signer-argument { "," signer-argument } ] ")"` | once | The login request's signer, for any destination: called before each attempt, it adds the signature headers after all other headers. |
| `body` | `api` | `auth-request`, the request lines | `"body" ( "form" \| "text" ) value` | once; not with `part` | The body of a post or a put: a form or a string, whose placeholders are resolved once. |
| `part` | `api` | `auth-request`, the request lines | `"part" data-name [ "file" value ] "=" value [ "charset" string ]` | not with `body` | A part of a multipart body; the parts of a request form one body. |
| `retry` | `api` | `auth-request`, the request lines | `"retry" "while" number "every" duration` | once | Retries a get after the delay while its response has the status, with no limit; it does not retry a fetch without a status. |
| `accept` | `api` | `auth-request`, the request lines | `"accept" code { "," code } [ "when" query "is" string { "," string } ]` | default: `200` | The accepted responses: the status codes, regardless of the body, or, with when, those whose body yields one of the values; a fetch without a status passes. |
| `next` | `api` | `auth-request`, the next and expires lines | `"next" name "=" query [ ( "+" \| "-" ) number ]` |  | A value of the login, read from the response of its request; the later requests and the login's headers can use it. |
<!-- end generated takes -->

## Codes

The diagnostic codes dc reports when it validates a specification:

<!-- generated codes -->
| Code | Meaning |
|---|---|
| `model.duplicate-auth` | Two logins with the same name. |
| `model.duplicate-next` | Two next lines of one login with the same name. |
| `check.unknown-auth` | A request or a login request names a login the specification does not declare. |
| `check.not-for-host` | A request whose URL, as written, targets an origin its login is not for. |
| `check.not-an-origin` | A value a login lists with for that is not an origin. |
| `auth.missing-line` | An oauth login without a client id, or with two. |
| `auth.client-proof` | An oauth login with no client authentication method (certificate, key, secret or tls), with two, or with one its grant cannot use: a JWT bearer grant is signed with a certificate or a key. |
| `auth.duplicate-claim` | Two claim lines of one login with the same name. |
| `auth.reserved-claim` | A claim that dc sets itself (iss, aud, iat, exp, jti), or scope or resource, which have their own lines. |
| `auth.claim-not-here` | A claim line in a login whose grant is not jwt bearer: only a JWT bearer grant takes claims from the specification. |
| `auth.not-an-issuer` | An issuer, written in full, that is not https://, a host, an optional port and path, with no query and no fragment. |
| `auth.tls-bundle` | bind tls without client tls, or with a source whose certificate is not the bundle of client tls: the resource server would not receive the certificate the token is bound to. |
| `auth.fapi-grant` | A login under profile fapi 2 whose grant FAPI 2.0 does not allow: it allows client credentials, refresh token and authorization code. |
| `auth.fapi-client-proof` | A login under profile fapi 2 whose client authenticates with a shared secret: FAPI 2.0 allows client key, client certificate or client tls. |
| `auth.fapi-unbound` | A login under profile fapi 2 whose token is not sender-constrained: FAPI 2.0 requires bind dpop or bind tls. |
| `auth.audience-unsigned` | audience token endpoint in a login that signs nothing: its client authenticates with client secret or client tls. |
| `auth.audience-fapi` | audience token endpoint in a login under profile fapi 2: FAPI 2.0 requires the issuer as the audience of the JWTs a client signs. |
| `auth.cycle` | A cycle of logins that use each other. |
| `auth.not-a-journey` | A login from or through a name that is not a browser journey of the specification. |
| `auth.not-for-grant` | A redirect or level line in a login whose grant is not authorization code, or a login of the authorization code grant without a redirect line. |
| `auth.not-a-redirect` | A redirect URI, written in full, that dc cannot intercept in the browser: it must be https://, or http:// to a loopback host, with a host and no fragment. |
| `auth.redirect-query` | A redirect URI, written in full, whose query contains state, code, iss or error, which the issuer's response adds to it: dc could not distinguish the client's parameters from the response's. |
| `auth.journey-taken` | A journey that a login of the authorization code grant goes through, and that another login also goes through or is from: a journey provides its session to one login only. |
<!-- end generated codes -->

A run fails at its start, or while it runs, when a login fails. Its message is `The login 'name' failed` with the
cause, and these causes have their own codes:

| Code | Cause |
|---|---|
| `address.refused` | An endpoint in the metadata is on a loopback, private or link-local address the operator does not allow. |
| `login.expired` | The session of a login from a journey, or of the authorization code grant, ended; such a login never runs again in the run. |
| `journey.origin-not-allowed` | The authorization endpoint of a login of the authorization code grant has an origin that `data.collector.journey.allowed-origins` does not list. |
| `journey.not-encrypted` | A login from or through a journey runs to a topic that is not encrypted. |
| `journey.no-session` | A journey ended its steps in the browser and left a login from it no cookie for its origins. |
