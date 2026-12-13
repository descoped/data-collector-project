---
title: "auth 1"
description: "The feature auth: logins by requests, OAuth 2.0 logins and logins from a journey, word by word."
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

This document is the reference of `auth 1`, the [feature](../glossary.md#feature) of
[logins](../glossary.md#login). It gives every block and word of `auth`, its rules and its codes. It is for people
who write specifications. The guide [Logins](../user/logins.md) shows how the words are used, with runs against the
Acme stand-in, and what the operator sets up. Where a login's session and its credentials may go is in
[Security](../user/security.md#where-credentials-go).

A login gives a request the credentials its source asks for. A specification declares each login once, by a name, as
a header line. A request or a feed of [`api`](api.md), or a crawl of [`crawl`](crawl.md), names the login it uses
with the line `auth name`. There are three kinds of login:

| Kind | Written | What gives its session |
|---|---|---|
| By requests | `auth name { ... }` | Requests the text writes, the headers built from their answers, and the cookies those answers set. |
| OAuth 2.0 | `auth name oauth { ... }` | dc, by the standard requests to an [issuer](../glossary.md#issuer). The session is `Authorization: Bearer` or `Authorization: DPoP`. |
| From a journey | `auth name from journey` | The cookies a journey's browser holds when its steps in the browser end ([journey 1](journey.md)). |

`auth` builds on `api`, `crawl` and `journey`. The block of a login by requests takes `api`'s request words (`get`,
`post`, `put`, `delete`, `header`, `signed by`, `body`, `part`, `retry`, `accept`, `next`), which stay `api`'s, so a
text with such a login names `api` too. `auth` adds its line `auth name` to the block of a request, a feed, a crawl
and a request of a journey by requests, and a connector may take it into its block. A text with a login names the
feature on its [`uses` line](../glossary.md#uses-line): `uses api 1, auth 1, ...`.

## An example

Acme's archive takes a token of its own. Acme's issuer gives a token by the JWT bearer grant, the archive exchanges it
for its own, and every request to the archive carries that one:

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

The request of `archive` names `auth acme`, so `acme` runs first and its token goes with the exchange. The request
`records` names `auth archive`. dc runs a login of this shape for real, a Maskinporten token exchanged for Altinn's, in
the deprecated collector [Altinn 3](https://github.com/descoped/data-collector-project/blob/master/collectors/altinn3/README.md).

## Grammar

In the notation of [the core's grammar](core.md#grammar). `auth` adds a login to the core's `header`, and the line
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

`method`, `request-line`, `next`, `query` and `value` are `api`'s and the core's. In a request of a login, the
`request-line` is one of `api`'s (`header`, `signed by`, `body` or `part`, `retry`, `accept`) or `auth name`, the
login it uses. A request of a login has no `fetch with`. After `from` stands the name of a journey of
[`journey`](journey.md), and after `through` too.

## The rules of a text

- **The order of the lines.** In a login by requests the requests come first, then the headers, then the `for` lines.
  In each request its lines come before its `next` and `expires` lines. In an `oauth` login `issuer` and the `client`
  lines come first, then `grant` and `audience`, in either order, then `redirect`, `scope`, `level`, `resource` and
  `claim`, then `bind` and `profile`, then `for`. A line out of order is `syntax.out-of-order`, and the reading goes
  on.
- **A login by requests** has at least one request and at least one `header` (`syntax.missing`). A request of a login
  has at most one `auth` and at most one `expires`.
- **An `oauth` login** has one `issuer` and one `grant` (`syntax.missing`, `syntax.repeated`), one `client id`
  (`auth.missing-line`), and exactly one line of how its client proves itself: `client certificate`, `client key`,
  `client secret` or `client tls` (`auth.client-proof`). It has at most one `audience`, `redirect`, `scope`, `level`,
  `bind` and `profile`, and each `claim` name once (`auth.duplicate-claim`). `resource` and `for` may repeat.
- **What belongs to a grant.** A login of the authorization code grant has a `redirect`, and only such a login has a
  `redirect` or a `level` (`auth.not-for-grant`). Only a login of the JWT bearer grant has `claim` lines
  (`auth.claim-not-here`). Only a login whose client signs, `client certificate` or `client key`, has `audience token
  endpoint` (`auth.audience-unsigned`), and not under `profile fapi 2` (`auth.audience-fapi`).
- **The version of FAPI** after `profile fapi` is `2`. Another number is `syntax.expected`.
- **Naming a login.** A request, a feed, a crawl, a request of a journey by requests and a request of a login name at
  most one login, with `auth name`. In a crawl it is the first line of the block, and elsewhere one of the request's
  lines. The name is a login of the specification (`check.unknown-auth`). A function that a request calls uses a
  login only when it names one itself. A connector names its logins as
  [Logins of a connector](#logins-of-a-connector) says.
- **Method words in a login.** In a login by requests, a method word followed by a value starts a request of the
  login, which has no name: `post "/token" {`.
- **Conformance.** A word of `auth` needs `auth 1` on the `uses` line, and a login by requests needs `api` there too
  (`spec.not-in-uses`, at the first such word).

The [table of words](#words) gives, for each word, where it stands and how often.

## Logins by requests

A login by requests is for a source that has no standard grant. Its block holds the requests that get a token, then
the headers the token gives, then the origins besides the source's that those headers may go to. This text reads
Acme's file folders with a token it gets by posting a user name and a password:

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

- **Its requests** run in order. Each is sent as a request function's is, with its own attempts and its `accept`, to
  the URL it names, which may be another host, such as a token endpoint. A request of a login carries only its own
  lines (its headers, its body, its `signed by`) and the session of the login it names with `auth`. It never carries
  the source's headers or the source's signer. Where it sets none, dc adds its `User-Agent`, an `Accept` from what its
  `next`, `expires` and `accept ... when` lines read, and the deployment's `Accept-Language`.
- **Its `next` values** are read from the answer of each request. The later requests of the login and its headers see
  them, and no function of the specification does. Two `next` lines of one login with the same name are
  `model.duplicate-next`.
- **Its headers** are filled from the `next` values and the specification's parameters when the login has run. They
  are the login's session, and every request that names the login carries them.
- **`expires after query seconds`** reads from the answer of its request how many seconds the headers hold, a whole or
  a decimal number, counted from the start of the login. Of several, the earliest wins. Without one, or with a time too
  long to count in milliseconds, the headers hold for the run, or until a `401`.
- **A secret it reads** goes only to an origin the secret is bound to (`data.collector.credentials.<name>.origins`), in
  a request of the login or in one of its headers. The password above is such a secret
  ([Secrets in a specification](../user/security.md#secrets-in-a-specification)).

### Its cookies

A `Set-Cookie` in an answer to one of the login's own requests, from one of the login's origins (the source's and its
`for` lines), joins the session. The later requests of the login, and every request that uses it, carry it in
`Cookie`, where both the cookie's own rules (RFC 6265) and the login's origins allow:

- only to one of the login's origins;
- to the host that set it alone when it has no `Domain`, else to the hosts of its `Domain`, and a `Domain` that the
  host which set it is not in drops the cookie;
- only where its `Path` matches, or, without one, under the directory of the request that set it;
- a `Secure` cookie only over `https`;
- never once it has ended, by `Max-Age` or `Expires`.

A cookie of the same name, domain and path replaces the one before, and one that ends at once removes it. The earliest
end of a cookie ends the session, as an `expires` does, and the login runs again before it. The cookies stay in memory
for the run, and are never stored or logged. A request that does not use the login carries none of them, and dc keeps
no cookie of any other answer.

When dc follows a redirect of one of the login's own requests, it keeps the `Set-Cookie` of each hop by the same rules,
and each hop carries the cookies that go to its URL.

## OAuth logins

`auth name oauth { ... }` is a standard OAuth 2.0 login. The text names the issuer, the client, how the client proves
itself and the grant, and dc makes the requests the standards describe. `auth 1` has four grants:

- the client credentials grant (RFC 6749 4.4), with any of the client's proofs;
- the JWT bearer grant (RFC 7523), a JWT that dc signs;
- the refresh token grant (RFC 6749 6), with a refresh token that a person's approval gave earlier;
- the authorization code grant (RFC 6749 4.1), a person's login at the issuer in the browser of a journey.

A token may be bound to a key dc holds, by DPoP (RFC 9449) or by the client's certificate (RFC 8705), and a login may
hold to the FAPI 2.0 Security Profile.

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

The lines of an `oauth` login stand in five groups, in the order of the tables below. The name of a key, a secret or a
bundle is not a secret. What it names is, and the text never holds it.

### The issuer and the client

These lines say who issues the token and how the client proves itself. A login has `issuer`, `client id` and one of the
four proofs.

| Line | What it says |
|---|---|
| `issuer value` | The issuer identifier: `https://`, a host, an optional port and path, no query and no fragment. Required, once (`auth.not-an-issuer`). |
| `client id value` | The client's id. Required, once. It is not a secret. |
| `client certificate "bundle"` | A certificate bundle whose key signs, its certificates beside (`x5c`, `x5t#S256`). |
| `client key "name"` | A private key in the secrets provider that signs, its key id beside (`kid`). |
| `client secret "name"` | A shared secret in the secrets provider, sent as HTTP Basic to the token endpoint only. Not with `grant jwt bearer`. |
| `client tls "bundle"` | A certificate bundle offered in mutual TLS (RFC 8705 `tls_client_auth`). Not with `grant jwt bearer`. |

### The grant and the audience

These lines say how dc gets the token. A login has one `grant`.

| Line | What it says |
|---|---|
| `grant client credentials` | The client credentials grant. |
| `grant jwt bearer` | The JWT bearer grant, signed with the `client certificate` or the `client key`. |
| `grant refresh token "name"` | The refresh token grant, with the refresh token the secrets provider holds under the name. |
| `grant authorization code through name` | A person's login at the issuer in the browser of the journey `name`, with a pushed request and PKCE. |
| `audience token endpoint` | What the login signs has the token endpoint as its `aud`, not the issuer ([The audience](#the-audience)). |

### What the grant asks for

These lines say what the token is for. Each is optional.

| Line | What it says |
|---|---|
| `redirect value` | The client's registered redirect URI, of the authorization code grant only, which requires it ([The authorization code grant](#the-authorization-code-grant)). |
| `scope value` | The scope, its values separated by spaces: the `scope` claim of a JWT bearer grant, the `scope` parameter of the others. |
| `level value` | The level of the person's login, of the authorization code grant only: asked for (`acr_values`) and required in the ID token's `acr`. |
| `resource value` | A resource the token is for (RFC 8707). Any number. |
| `claim name = value` | A further claim of a JWT bearer grant. Never `iss`, `aud`, `iat`, `exp`, `jti`, `scope` or `resource` (`auth.reserved-claim`). |

### Binding, profile and origins

These lines say who can use the token, the profile the login holds to, and where its session may go.

| Line | What it says |
|---|---|
| `bind dpop` | Binds the token to a key dc makes for the run; every request carries a proof of it ([DPoP](#dpop)). |
| `bind tls` | Binds the token to the certificate of `client tls` ([Certificate-bound tokens](#certificate-bound-tokens)). |
| `profile fapi 2` | Holds the login to the FAPI 2.0 Security Profile ([Profile fapi 2](#profile-fapi-2)). |
| `for value` | An origin besides the source's that the session may go to. Any number. |

### Discovery

dc reads the issuer's metadata once for the run, before the first token request. It asks first for RFC 8414's
`/.well-known/oauth-authorization-server`, which goes between the host and the path of the issuer: the issuer
`https://login.example.com/tenant` has it at `https://login.example.com/.well-known/oauth-authorization-server/tenant`.
Only when that answer is `404` or `410` does dc ask for OpenID Connect's `/.well-known/openid-configuration` after the
issuer. Any other failure of the first request, after its [attempts](#the-token-request-and-its-attempts), fails the
login, and so does a redirect, since dc follows no redirect of an issuer.

The `issuer` of the metadata must be the text's exactly, a trailing `/` included, or the login fails. From the metadata
dc takes:

- `token_endpoint`, an `https` URL, where the token request goes. The text never names it, and it may be at another
  origin than the issuer.
- `mtls_endpoint_aliases.token_endpoint` (RFC 8705), an `https` URL, where the token request of `client tls` goes when
  the metadata has one.
- `token_endpoint_auth_signing_alg_values_supported`, the algorithms the issuer takes for what dc signs
  ([Signed JWTs](#signed-jwts)).
- `dpop_signing_alg_values_supported`, the algorithms the issuer takes for a DPoP proof ([DPoP](#dpop)).
- `tls_client_certificate_bound_access_tokens`, whether the issuer binds tokens to certificates.
- for the authorization code grant, `authorization_endpoint`, `pushed_authorization_request_endpoint`,
  `code_challenge_methods_supported`, `authorization_response_iss_parameter_supported`,
  `id_token_signing_alg_values_supported` and `jwks_uri`.

The token endpoint and its mTLS alias come from the metadata, so they pass dc's
[address guard](../glossary.md#address-guard) as a host the text does not write. One on a private, loopback or
link-local address is refused (`address.refused`) unless the operator allows its address with
`data.collector.http.allowed-addresses` ([The address guard](../user/security.md#the-address-guard)). The metadata
request goes to the issuer's own host, which the text writes, and passes.

### The client

- **`client certificate "bundle"`** names a certificate bundle the server loaded
  ([Client certificates](../user/security.md#client-certificates)). Its private key signs. Its certificates go with
  what it signs as `x5c`, each checked for validity, with the SHA-256 thumbprint of the first as `x5t#S256` (RFC 7515
  4.1.8), by which an issuer that does not read `x5c` finds the certificate it registered.
- **`client key "name"`** names a private key in the server's secrets provider: a JWK of type `RSA`, `EC` on P-256 or
  `OKP` Ed25519, with its private part, or PKCS#8 as PEM or DER. A shared key (a JWK of type `oct`) is refused, and so
  is an RSA key of fewer than 2048 bits. The key id (`kid`) is the JWK's `kid`, or else the key's JWK thumbprint (RFC
  7638, SHA-256). The key is read into guarded memory when it signs and closed when the signature is made.
- **`client secret "name"`** names a shared secret in the secrets provider. It goes as `Authorization: Basic`, the
  client id and the secret each form-encoded (RFC 6749 2.3.1), to the token endpoint and nowhere else.
- **`client tls "bundle"`** names a certificate bundle the server loaded. The token request goes through a client of
  the login's own that offers the bundle in the TLS handshake, to the issuer's mTLS alias when the metadata names one,
  with `client_id` in the form. The bundle's trust anchors are the ones the issuer's certificate is checked against.

### Credentials bound to issuers

The operator binds each credential, by the name the text gives it, to the issuers it may go to, with
`data.collector.credentials.<name>.issuers`. At the start of a run, before anything is sent, the credential of every
`oauth` login the text declares, and its refresh token, must be bound to the login's issuer. A login that is not fails
the run with a message that names the login and the credential. A login's credential is never a value: a name bound
to issuers only cannot be read with `secret 'name'`.
[A login's credentials and their issuers](../user/security.md#a-logins-credentials-and-their-issuers) has the rules.

### The client credentials grant

The token request is a form of `grant_type=client_credentials`, the `scope` when there is one, each `resource`, and
the client's proof:

| Proof | What the request carries |
|---|---|
| `client certificate` | `client_id` and a `client_assertion`, a [signed JWT](#signed-jwts) (`private_key_jwt`, RFC 7523 2.2) |
| `client key` | the same as `client certificate` |
| `client secret` | `Authorization: Basic`, and nothing of the client in the form |
| `client tls` | `client_id`, over mutual TLS with the bundle |

With an assertion, the form has `client_assertion_type=urn:ietf:params:oauth:client-assertion-type:jwt-bearer`. RFC
7521 4.2 lets the `client_id` go beside an assertion, and some issuers require it.

### The JWT bearer grant

The token request is a form of `grant_type=urn:ietf:params:oauth:grant-type:jwt-bearer` and `assertion`, a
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
| each `claim` | its value, as text |

The grant is the client's proof, and the request carries no other client authentication. The grant is signed, so the
client line is `client certificate` or `client key` (`auth.client-proof`). These are the claims Digdir lists for
Maskinporten, which dc meets in the deprecated collector [FREG](https://github.com/descoped/data-collector-project/blob/master/collectors/freg/README.md).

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

`grant refresh token "name"` names a refresh token in the server's secrets provider, which a person's approval gave the
client earlier, outside dc. It is a credential, as a key is: bound to the issuers it may go to
([Credentials bound to issuers](#credentials-bound-to-issuers)), never a value, never in the text.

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

- **The request.** A form of `grant_type=refresh_token`, `refresh_token`, the `scope` when there is one and each
  `resource`, with the client's proof as for the client credentials grant.
- **Rotation.** An issuer that rotates refresh tokens (RFC 9700 4.14) answers with a new `refresh_token` and never
  takes the old one again. So as soon as the token endpoint answers `2xx` with JSON, before anything else of the answer
  is checked, dc writes a `refresh_token` that differs from the one it sent to the secrets provider, as a new version
  of the secret. Then the rest of the answer is checked. An answer that fails a check fails the login, its access token
  goes nowhere, and the new refresh token is kept.
- **A write that fails** fails the login and the run, and the new access token goes nowhere. The message names the
  secret, never a value, and says that it holds a used refresh token. The operator then gives the client a new one.
- **Sent again only when it was not taken.** A refresh grant is sent again only after a `429` or a `503`, and waits at
  most 15 seconds between attempts. A `Retry-After` that asks for longer fails the login. No answer or another `5xx`
  fails the login at once, since the issuer may have used the refresh token.
- **A provider that can write.** The first run of a server process that holds a refresh token reads it and writes it
  back as a new version, before anything is sent. A provider that cannot write, such as `mounted`, refuses the run. dc
  does this once in a server process for each provider and name.
- **One renewal at a time.** A task whose refresh token another running task of the server holds is refused at its
  start. Instances of dc that share a [store of host state](../glossary.md#store-of-host-state) renew one refresh token
  one at a time, under a lock in the store whose lease ends two minutes after it was last renewed. The holder renews
  the lease every 40 seconds and checks it before each attempt, and fails the login when it has lost it. A renewal that
  cannot take the lock within three minutes, or cannot reach the store, fails the login.

### The authorization code grant

`grant authorization code through name` is a person's login at the issuer (RFC 6749 4.1) in the browser of the journey
of the name, with a pushed authorization request (RFC 9126), PKCE (RFC 7636) and the client's `redirect`, which dc
catches in the browser. [A person's login through a journey](../user/logins.md#a-persons-login-through-a-journey) has a
whole text and its steps, and [A login through a journey](journey.md#a-login-through-a-journey) the rules of that
journey.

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

- **What the issuer must offer.** Its metadata names an `authorization_endpoint` and a
  `pushed_authorization_request_endpoint`, and its `code_challenge_methods_supported` lists `S256`. Under
  `profile fapi 2` its `authorization_response_iss_parameter_supported` is `true`. An issuer that does not offer these
  is refused before anything is sent to it. So is one whose authorization endpoint has an origin that
  `data.collector.journey.allowed-origins` does not list (`journey.origin-not-allowed`).
- **The redirect URI.** `https://`, or `http://` to a loopback host, with a host and no fragment
  (`auth.not-a-redirect`), and no `state`, `code`, `iss` or `error` in its query (`auth.redirect-query`). dc serves
  nothing there.
- **The pushed request.** dc makes a new state, nonce and PKCE verifier for the login, 32 random bytes each in
  base64url. It posts `response_type=code`, the `client_id`, the `redirect_uri`, the `scope`, the `state`, the
  `nonce`, the `code_challenge` and `code_challenge_method=S256`, `acr_values` for a `level`, and each `resource`. They
  go to the pushed authorization request endpoint (its mTLS alias for `client tls`), with the client's proof, and under
  `bind dpop` a DPoP proof, which binds the code to dc's key (RFC 9449 10). The answer must be `201` with a
  `request_uri` and an `expires_in`.
- **The browser.** The journey opens the issuer's `authorization_endpoint` with the `client_id` and the `request_uri`
  only, and the person logs in there. Its last step, `wait for redirect`, waits until the issuer sends the browser to
  the redirect URI with the request's state, which the session catches before the request leaves the browser.
- **The redirect.** Its `state` must be the request's. Its `iss` (RFC 9207) must be the issuer exactly, and it is
  required when the metadata says the issuer sends it and under `profile fapi 2`. It holds one `code` and no `error`.
  An `error` fails the login with its code, never its description.
- **The token request.** `grant_type=authorization_code`, the `code`, the `redirect_uri` and the `code_verifier`, with
  the client's proof and the DPoP proof. It is sent again only after a `429` or a `503`, since a code may have been
  used. The answer is checked as every token is ([The token](#the-token)).
- **Once in a run.** A person was needed and is not there again, so the login never runs again in the run. A
  `refresh_token` the issuer gives is held in guarded memory for the run alone and never written anywhere. It renews
  the token when the token ends or a request is answered `401`, by a refresh grant sent again only after a `429` or a
  `503`. Without one, the login fails with `login.expired` when its token ends, and a later run
  [resumes](../glossary.md#resume) from the pages this run committed.

#### The ID token

With `openid` in the scope, or a `level`, the answer must have an `id_token`, and one it has is checked as OpenID
Connect Core 3.1.3.7 and RFC 8725 say:

- **Its signature.** A JWS signed with `RS256`, `RS384`, `RS512`, `PS256`, `PS384`, `PS512`, `ES256`, `ES384`,
  `ES512` or `EdDSA`, under `profile fapi 2` only `PS256`, `ES256` or `EdDSA`, and one that the metadata's
  `id_token_signing_alg_values_supported` lists when it lists some. Never `none` or an HMAC.
- **Its key.** The key of the issuer's `jwks_uri` that its `kid` names, read once again when none does. A `jwk`, `jku`,
  `x5u` or `x5c` in the token is never read.
- **Its claims.** `iss` is the issuer, `aud` holds the client id, and `azp` is the client id when there are several
  audiences or it has one. `exp` is not past and `iat` not ahead, each within 10 seconds. `nonce` is the request's,
  `acr` is the `level`, a `sub` is there, and `at_hash`, when it is there, is the access token's.

A failure names the check, never a claim.

### Signed JWTs

What dc signs, a JWT bearer grant or a client assertion, holds `iat` now, `exp` 60 seconds after it, and `jti` a new
random UUID, so none is ever sent twice. A client assertion (`typ` `client-authentication+jwt`) holds `iss` and `sub`,
both the client id, and `aud`, the issuer, one value. Its header holds `alg`, `typ`, and `x5c` and `x5t#S256` for a
`client certificate` or `kid` for a `client key`. Each value is filled in from the specification's parameters, as
every value is.

The algorithm is the key's, never `none` and never an HMAC. An RSA key signs with `PS256`, `RS256`, `RS384` or
`RS512`, an EC key on P-256 with `ES256`, and an Ed25519 key with `EdDSA`. A JWK that names its `alg` signs with that
one only. Of these, dc takes the first, in that order, that the issuer's
`token_endpoint_auth_signing_alg_values_supported` lists.

When the metadata names no such list, an RSA key signs with `RS256`, which every issuer takes, and a key of another
kind with its one algorithm. An issuer that takes none of the key's algorithms fails the login before anything is
signed.

### The audience

RFC 7523bis, the revision of RFC 7523 for client authentication, and FAPI 2.0 make the issuer the one audience of what
a client signs, and dc signs so by default. RFC 7523 as first published let the audience be the token endpoint, and
some issuers still read that one alone. No field of the metadata says which one an issuer reads, so the text says it:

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
the issuer's metadata, one value, and a client assertion is of `typ` `JWT`, as RFC 7523 had it. Everything else is as
without the line. A login that signs nothing, whose client is a `client secret` or `client tls`, cannot say it
(`auth.audience-unsigned`), nor can a login under `profile fapi 2` (`auth.audience-fapi`).

The line holds for every assertion the login signs, the client assertion of a pushed authorization request too. RFC
9126 only requires a pushed authorization request endpoint to accept the issuer, so check what the issuer documents
before using the line with the authorization code grant.

### The token request and its attempts

The form is encoded strictly as `application/x-www-form-urlencoded`, each name and value URL-encoded, a `:` as `%3A`.
Besides what the grant needs, the request sends `Accept: application/json`, dc's `User-Agent`, and `Accept-Language`
when the deployment names languages. Each attempt at the token endpoint signs its own grant or client assertion, with a
new `jti` and `iat`.

The token request and the request of the metadata are tried at most 3 times. One is tried again only after a `429`, a
`5xx` other than `501`, or no answer, within the host's retry budget
([Attempts and refusals](../user/logins.md#attempts-and-refusals)). The refresh grant and the code of the
authorization code grant are sent again only after a `429` or a `503`. Any other answer is final:

- **A redirect** (`3xx`) fails the login. dc follows none and sends the request nowhere else.
- **An error** (`4xx`) fails the login with its status and its OAuth `error` code, such as
  `refused it: 400 invalid_grant`. dc logs the status, the code and the `error_description`, with every value the
  request sent masked as `****`. The description never reaches the run's failure.

When the attempts are spent the login has failed, for the rest of the run.

### The token

The answer is a JSON object whose `token_type` is `Bearer` (in any case), or `DPoP` under `bind dpop`, and whose
`access_token` is not empty. `expires_in`, when it is there, is how many seconds the token holds from the start of the
login. The session of the login is one header that dc sets, `Authorization: Bearer <the token>`, or
`Authorization: DPoP <the token>` with a proof under `bind dpop`. The text writes no header for it, and dc never
decodes the token. A token of another type than the login asks for fails the login: under `bind dpop`, a `Bearer`
token is one the issuer did not bind, and it goes nowhere.

### DPoP

`bind dpop` binds the token to a key dc holds (RFC 9449), so a token that leaks is of no use without the key.

- **The key.** An EC key on P-256, made in memory at the login's first run and used for every renewal of the run. It is
  never exported, written, stored or logged. A proof is signed with `ES256`. Under `profile fapi 2`, or when the
  metadata lists `dpop_signing_alg_values_supported`, the issuer must take `ES256`, or the login fails before anything
  is sent.
- **A proof for every request and every attempt.** Each request the session goes with, and each token request, carries
  a new proof in the `DPoP` header. It is a JWT of `typ` `dpop+jwt`, whose header holds the public key (`jwk`). Its
  claims are a new random `jti`, `iat` now, `htm` the method, `htu` the URL without its query and fragment, `ath` the
  SHA-256 of the access token for a request to a resource, and `nonce` when the origin gave one. A request sent again,
  after a `503` or a `401`, carries a new proof.
- **Nonces.** A server may ask for a nonce of its own in the proofs (RFC 9449 8 and 9). The token endpoint answers
  `400` with `error` `use_dpop_nonce` and the nonce in `DPoP-Nonce`, and a resource answers `401` with
  `use_dpop_nonce` in `WWW-Authenticate` and the nonce. dc keeps the nonce for that origin and sends the request again
  once, with a new proof that carries it. That is neither a renewal of the login nor an attempt. A `DPoP-Nonce` on any
  other answer replaces the nonce of its origin.
- **Where it goes.** The token and its proof go only where the session goes, and the token request's proof only to the
  token endpoint.

### Certificate-bound tokens

`bind tls` binds the token to the client's certificate (RFC 8705 3). The login's client line is `client tls "bundle"`,
and the source offers the same bundle with `certificate`, so that the resource server sees the certificate the token
is bound to. A text that does not is refused with `auth.tls-bundle`. The issuer's metadata must say
`tls_client_certificate_bound_access_tokens` is `true`, or the login fails before the token request. The token is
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

`profile fapi 2` holds the login to the FAPI 2.0 Security Profile. dc checks it in three places.

1. **When the text is checked.** The grant is `client credentials`, `refresh token` or `authorization code`, never
   `jwt bearer` (`auth.fapi-grant`). The client proves itself with `client key`, `client certificate` or `client tls`,
   never a client secret (`auth.fapi-client-proof`). The token is bound with `bind dpop` or `bind tls`
   (`auth.fapi-unbound`). What dc signs has the issuer as its audience, never `audience token endpoint`
   (`auth.audience-fapi`).
2. **At the start of the run**, before anything is signed or sent. The metadata came over TLS 1.2 or 1.3. The client's
   key is an RSA key of 2048 bits or more, an EC key, or Ed25519. What dc signs is signed with `PS256`, `ES256` or
   `EdDSA`, one the issuer's `token_endpoint_auth_signing_alg_values_supported` lists, and never `RS256`. Under
   `bind dpop` the issuer takes `ES256` for proofs, and under `bind tls` it binds tokens to certificates. For the
   authorization code grant the issuer offers pushed authorization requests, PKCE with `S256` and the `iss` of RFC
   9207.
3. **On every answer of the issuer**: the metadata, the pushed authorization request endpoint, the token endpoint and
   the `jwks_uri`. Each came over TLS 1.2 or 1.3, and an ID token is signed with `PS256`, `ES256` or `EdDSA`.

A login of `client key`, `grant client credentials` and `bind dpop` passes. A JWT bearer grant, or a client secret with
an unbound token, does not, and such a login is written without `profile fapi 2`. The profile states what the text
promises, and says nothing of the issuer.

### The issuer's clock

What dc signs holds `iat` and `exp` from dc's clock, and an issuer refuses a grant from a clock too far from its own.
When the `Date` of an answer of the issuer's metadata or its token endpoint is more than 10 seconds off dc's clock,
dc logs a warning once a run, naming the login and how many seconds. The login goes on.

## Logins from a journey

`auth name from journey` takes its session from the browser of a journey: the cookies the browser holds for the
source's origin, and for the origins the login lists with `for`, when the journey's steps in the browser end. Its
block is optional and holds only `for` lines. The login runs once and never again in the run (`login.expired`), needs
an encrypted topic, and fails the run with `journey.no-session` when the browser holds no cookie for its origins.
[A login from a journey](journey.md#a-login-from-a-journey) has its rules, and
[A journey in a browser](../user/journeys.md#a-journey-in-a-browser) a whole text and its run.

## Logins of a connector

A [connector](README.md#connectors), the feature of a plug-in that walks one product, takes the line `auth name` into
its block, as a crawl does. That is the login of the block, whose session goes to the origin of the source's URL and
to the origins the login lists with `for`. A word of a connector may also have a slot of the kind `login`
([Slots](#slots)), which names another login, as in a line `pages with auth reader at "https://pages.example.com"`. A
connector with such a slot builds on `auth`, so its text names `auth 1` on its uses line.

- **The block's login** is a login of the specification (`check.unknown-auth`, at the field `login` of the
  connector's address).
- **A login in a slot** is a login of the specification (`connector.unknown-login`). A login in a slot other than the
  block's own lists its origins with `for` (`connector.login-origins`). It goes only to those origins, never to the
  source's, whose credential is the block's login.
- **In a run** each request of the connector goes with the login it names, and only to the origins that login may go
  to (`connector.origin`). A `401` runs that login again, and no other. A request that names a login the block names
  neither in its `auth` line nor in a slot fails the run (`connector.login`).

[The connector's logins](../user/connectors.md#the-connectors-logins) shows a whole text.

## A login that uses another

A request of a login may name another login with `auth`. It is then sent with that login's session, and that login
runs first, as the exchange in [the example](#an-example) does. A login may use another, never one that uses it:
logins that use each other in a ring, a login that uses itself among them, are refused with `auth.cycle`, at the
first of them. [A login that uses another](../user/logins.md#a-login-that-uses-another) shows the diagnostic.

## When a login runs, and renewal

A login runs before the first request that uses it, once for the run, and never twice at the same time. It runs again
before its session ends, when less of its time is left than a tenth of it or 30 seconds, whichever is less, and again
on a `401`. [When a login runs](../user/logins.md#when-a-login-runs) tells it as a user meets it. The rules in full:

- **Its time** comes from `expires`, from `expires_in`, or from the earliest end of a login's cookie. A token of 3
  seconds is renewed after 2.7 seconds.
- **A `401`** to a request that uses the login, which neither its `accept` nor its `retry while` takes and which asks
  for no DPoP nonce, runs the login again. The request is sent once more with the new session, outside its attempts,
  and the requests that got a `401` with the same session wait for the one new login. A second `401` fails the
  request at once.
- **A run that resumes** runs its logins again.
- **A person's login runs once.** A login of the authorization code grant runs when its journey ends its steps in the
  browser, and a login from a journey takes its session then. Neither runs again: the first renews by its refresh
  token, and both end with `login.expired`.
- **A login that fails fails the run** with `The login 'name' failed` and its cause, and the request that needed it is
  not sent. Every later request that needs it fails with the same cause, without running it again.

A login fails when its requests fail after their attempts, or when the metadata cannot be read or names another
issuer. It fails when its credential is not bound to its issuer, or when the token endpoint refuses, redirects or fails
every attempt. It fails when the token is not of the type the login asks for, or when a rotated refresh token cannot be
written. It fails when a check of `bind` or `profile fapi 2` fails, when a query or a header of it fails, or when a
renewal fails.

## What a login sees, and its secrets

- **What it sees.** A login sees the specification's parameters, never a name of the request that uses it. A request
  of a login by requests sees the `next` values of the requests before it. A `next` and an `expires` see those of
  their own request before them, and the headers see all of them. A `next` of a login is set only inside it.
- **Its values are secret.** What a login gives and what it sends to get it never reach a log, an exception message,
  the health output, a manifest or a dry run's answer. Every header a login gives, `Cookie`, `Set-Cookie`, and every
  header its own requests fill from a template, a setting, a secret or a call, is shown as `****`
  ([What never reaches a log or an answer](../user/security.md#what-never-reaches-a-log-or-an-answer)). A login
  writes nothing to the stream.
- **In a [dry run](../glossary.md#dry-run)** no login runs. A request that uses one names its login and shows each
  header of the login as `****`, and `DPoP` as `DPoP: ****`, with no proof made.

## Where its session goes

A login's session goes to the origin of the source's URL and to each origin its `for` lines name, and nowhere else. A
request that names the login and goes to another origin fails before it is sent. When its text writes the URL whole,
the check refuses it with `check.not-for-host`. A crawl's login goes to the same origins, for every request of the
crawl, `robots.txt` and sitemaps included:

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

An `oauth` login's own requests go where the issuer's metadata says, which must be `https`. The metadata request goes
to the issuer's host with nothing of the client's. The token request goes to the token endpoint the metadata names,
and an assertion's `aud` binds it to the issuer, or to that token endpoint with `audience token endpoint`. The session
goes to the token endpoint's origin only when the login lists it with `for`.
[Where credentials go](../user/security.md#where-credentials-go) has the rules for every credential, redirects
included.

## Checks on the model

dc checks the logins of a text with the checks of [`api`](api.md), which check a request of a login as a request
function's, and these:

- a request, a feed, a crawl, a request of a journey by requests, a request of a login or a connector that names a
  login the specification does not have (`check.unknown-auth`), or whose URL, as its text writes it, goes to an
  origin its login is not for (`check.not-for-host`);
- a `for` line written whole that is not an origin (`check.not-an-origin`);
- logins that use each other in a ring (`auth.cycle`, at the first of them);
- a login from or through a name that is not a journey in a browser of the specification (`auth.not-a-journey`), and
  a journey that a login of the authorization code grant goes through and that another login goes through or is from
  (`auth.journey-taken`);
- a redirect URI written whole that dc cannot catch (`auth.not-a-redirect`), and one whose query names `state`,
  `code`, `iss` or `error`, which the issuer's answer adds (`auth.redirect-query`);
- a `claim` that dc sets itself, or `scope` or `resource` (`auth.reserved-claim`);
- a JWT bearer grant whose client line is `client secret` or `client tls`, which cannot sign it (`auth.client-proof`);
- an issuer written whole that is not an issuer identifier (`auth.not-an-issuer`);
- `bind tls` whose client line is not `client tls`, or whose bundle the source's `certificate` does not name
  (`auth.tls-bundle`);
- `audience token endpoint` in a login whose client line is `client secret` or `client tls`, which signs nothing
  (`auth.audience-unsigned`);
- under `profile fapi 2`, a grant FAPI 2.0 does not take (`auth.fapi-grant`), a client secret
  (`auth.fapi-client-proof`), no `bind` (`auth.fapi-unbound`), or `audience token endpoint` (`auth.audience-fapi`);
- a login in a slot of a connector that the specification does not have (`connector.unknown-login`), or that is not
  the block's own and lists no origin with `for` (`connector.login-origins`).

The reading of the text reports what the model cannot hold, before these checks: `auth.missing-line`,
`auth.client-proof` for no proof or two, `auth.duplicate-claim` and `auth.not-for-grant`.

This text signs a JWT bearer grant with a client secret, sets the claim `iss` itself, and sends its login to a host
that is not the source's:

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

`just check acme-wrong.dc` prints each mistake with its code, the address of what it is about, and its line and
column. `POST /specifications/validate` gives the same diagnostics as JSON
([The diagnostic object](../user/rest-api.md#the-diagnostic-object)):

```
acme-wrong.dc: ERROR check.not-for-host records (url) at acme-wrong.dc:15:15: The login acme is not for the host of the request records: a login's headers go to the origin of the source's URL and to the origins it lists with for, and this URL goes to another
acme-wrong.dc: ERROR auth.reserved-claim auth acme:claims[iss] at acme-wrong.dc:12:5: The login acme has the claim iss, which dc sets itself in the grant it signs
acme-wrong.dc: ERROR auth.client-proof auth acme:client at acme-wrong.dc:10:5: The login acme has the JWT bearer grant, which is signed, and its client proves itself with secret: a JWT bearer grant needs client certificate or client key
```

A login's diagnostics have the address `auth name`, with a part after `:` for a line of it: `auth acme:client`,
`auth acme:claims[iss]`, `auth site:origins[0]` for its first `for` line.

## Blocks and words

The tables below are written from the tables the parser reads, as the JSON document of `auth` is.

### Blocks

<!-- generated blocks -->
| Block | What it is | Its lines, in order | Has one at least of |
|---|---|---|---|
| `auth` | A login by requests: its requests, at least one, then the headers it gives, then the origins beside the source's that those headers may go to. | the requests, then the headers, then the origins | a request |
| `auth-request` | The lines of a request of a login, the login it uses among them, then the values it reads and when its headers expire. | the request lines, then the next and expires lines |  |
| `oauth` | A standard OAuth 2.0 login: the issuer and the client, the grant and the audience of what it signs, what the grant asks for, how its token is bound and the profile it meets, then the origins beside the source's that its session may go to. | the issuer and the client, then the grant and the audience, then what the grant asks for, then the binding and the profile, then the origins |  |
| `auth-from` | The origins beside the source's whose cookies of the journey's session the login takes, and that its session may go to. | the origins |  |
<!-- end generated blocks -->

### Slots

Besides [the core's](core.md#slots) and [api's](api.md#slots):

<!-- generated slots -->
| Slot | What is written there |
|---|---|
| `login` | The name of a login the specification declares, in a word of a connector that says what the login is for: the connector's requests for that send its session, where it goes to the origin of the source's URL or to one the login lists. |
<!-- end generated slots -->

### Words

<!-- generated words -->
| Word | Stands in | Written | Rules | Meaning |
|---|---|---|---|---|
| `auth` | `specification`, the headers | `"auth" name ( "{" auth-block "}" \| "oauth" "{" oauth-block "}" \| "from" name [ "{" auth-from-block "}" ] )` |  | A login: by requests, a block of the requests that get a token and the headers the token gives, with the cookies its own responses set; oauth, a standard OAuth 2.0 login whose token dc gets and sends as Authorization: Bearer, or as DPoP with a new proof for each request, by a grant dc makes alone or by a person's login in a journey's browser; or from a journey, whose session is the cookies the journey's browser holds when its browser steps end, read once and kept as a login by requests keeps its own. Its session goes only to the origin of the source's URL and to those the login lists. |
| `auth` | `request`, the request lines | `"auth" name` | once | The login whose session the request sends; the request goes to the origin of the source's URL or to one the login lists. |
| `auth` | `feed`, the request lines | `"auth" name` | once | The login whose session the request sends; the request goes to the origin of the source's URL or to one the login lists. |
| `auth` | `journey-request`, the request lines | `"auth" name` | once | The login whose session this request of a journey sends; the request goes to the origin of the source's URL or to one the login lists. |
| `auth` | `crawl`, the login | `"auth" name` | once | The login whose session every request of the crawl sends, robots.txt and sitemaps too, where it goes to the origin of the source's URL or to one the login lists. |
| `for` | `auth`, the origins | `"for" value` |  | An origin beside the source's that the login's session may go to; a request that names the login and goes to any other origin fails before it is sent. |
| `auth` | `auth-request`, the request lines | `"auth" name` | once | The login whose session this request of a login sends: a login may use another, never one that uses it; the request goes to the origin of the source's URL or to one that login lists. |
| `expires` | `auth-request`, the next and expires lines | `"expires" "after" query "seconds"` | once | How long the login's headers hold, read from the response; dc renews them a little before that, and the login runs again. |
| `issuer` | `oauth`, the issuer and the client | `"issuer" value` | required; once | The authorization server: dc reads its metadata (RFC 8414, else OpenID Connect discovery), requires the metadata's issuer to be this one exactly, and takes the token endpoint from it. |
| `client` | `oauth`, the issuer and the client | `"client" ( "id" value \| "certificate" string \| "key" string \| "secret" string \| "tls" string )` |  | The client: its id, once and required, and how it proves itself, once: certificate, the bundle whose key signs and whose certificates go with what it signs (x5c), with the SHA-256 thumbprint of its certificate (x5t#S256); key, a private key that signs, its key id with what it signs (kid); secret, a shared secret, sent as HTTP Basic to the token endpoint only; tls, mutual TLS with the bundle at the issuer's endpoints. The operator binds each credential to the issuers it may go to. |
| `grant` | `oauth`, the grant and the audience | `"grant" ( "jwt" "bearer" \| "client" "credentials" \| "refresh" "token" string \| "authorization" "code" "through" name )` | required; once | How the login gets its token: jwt bearer, the JWT bearer grant of RFC 7523, a JWT dc signs with the client's key or certificate and posts as the grant, with only iss (the client id), aud (the issuer, or the token endpoint with audience token endpoint), iat, exp (60 seconds after), jti, scope, resource and the claim lines; or client credentials, the grant of RFC 6749 4.4, the client proving itself with its client line: a signed assertion (private\_key\_jwt, with the client id beside it) for key and certificate, HTTP Basic for secret, mutual TLS for tls; or refresh token, the grant of RFC 6749 6 with the refresh token the worker's secrets provider holds under the name, the client proving itself as for client credentials, and a refresh token the issuer rotates written back before the new access token is used; or authorization code, the grant of RFC 6749 4.1 with a pushed authorization request (RFC 9126) and PKCE (RFC 7636): a person logs in at the issuer in the browser of the journey, dc catches the issuer's redirect there before it leaves the browser, checks its state and iss (RFC 9207), exchanges the code, the client proving itself as for client credentials, and checks the ID token; it is never run again in a run, and a refresh token it gives is held in guarded memory for the run alone. |
| `audience` | `oauth`, the grant and the audience | `"audience" "token" "endpoint"` | once | The audience (aud) of what the login signs, its client assertion and its JWT bearer grant, is the token endpoint of the issuer's metadata, as RFC 7523 3 has it, in place of the issuer, as RFC 7523bis and FAPI 2.0 have it; a client assertion is then of typ JWT, in place of client-authentication+jwt. For an issuer that reads that audience alone: no metadata says which one an issuer reads. |
| `redirect` | `oauth`, what the grant asks for | `"redirect" value` | once | The client's redirect URI, of the authorization code grant alone, which it requires: the issuer sends the person's browser there with the code, and dc catches that navigation in the journey's browser before it leaves it; dc serves nothing there. |
| `scope` | `oauth`, what the grant asks for | `"scope" value` | once | The scope the login asks for: in a JWT bearer grant its scope claim, in the other grants its scope parameter; with openid, an authorization code grant requires an ID token. |
| `level` | `oauth`, what the grant asks for | `"level" value` | once | The level of the person's login, of the authorization code grant alone: dc asks for it (acr\_values) and requires it in the ID token (acr), exactly. |
| `resource` | `oauth`, what the grant asks for | `"resource" value` |  | A resource the token is for (RFC 8707): in a JWT bearer grant its resource claim, in a client credentials grant a resource parameter. |
| `claim` | `oauth`, what the grant asks for | `"claim" data-name "=" value` |  | A further claim of a JWT bearer grant, such as consumer\_org; never one dc sets, nor scope or resource. |
| `bind` | `oauth`, the binding and the profile | `"bind" ( "dpop" \| "tls" )` | once | Binds the token to dc, so that it is of no use to whoever takes it: dpop, DPoP (RFC 9449), a key dc makes in memory for the run that signs a new proof for every request and every attempt, the token sent as Authorization: DPoP; tls, certificate-bound tokens (RFC 8705), bound to the certificate of client tls, which the source's certificate offers at the resource server too. |
| `profile` | `oauth`, the binding and the profile | `"profile" "fapi" number` | once | The login must meet the FAPI 2.0 Security Profile: the grant client credentials, refresh token or authorization code (whose issuer must offer PAR, PKCE with S256 and the iss of RFC 9207), the client proving itself with a key, a certificate or mutual TLS, a bound token, and only PS256, ES256 or EdDSA, for what dc signs and for an ID token; dc checks the text before the run, the issuer's metadata and the key at its start, and every answer. |
| `for` | `oauth`, the origins | `"for" value` |  | An origin beside the source's that the login's session may go to; a request that names the login and goes to any other origin fails before it is sent. |
| `for` | `auth-from`, the origins | `"for" value` |  | An origin beside the source's whose cookies of the journey's session the login takes and that its session may go to; a request that names the login and goes to any other origin fails before it is sent. |
<!-- end generated words -->

### Words of api it takes

<!-- generated takes -->
| Word | Of | Stands in | Written | Rules | Meaning |
|---|---|---|---|---|---|
| `get` | `api` | `auth`, the requests | `"get" value "{" auth-request-block "}"` |  | A request of the login, sent in order with the others; it has no name. |
| `post` | `api` | `auth`, the requests | `"post" value "{" auth-request-block "}"` |  | A request of the login, sent in order with the others; it has no name. |
| `put` | `api` | `auth`, the requests | `"put" value "{" auth-request-block "}"` |  | A request of the login, sent in order with the others; it has no name. |
| `delete` | `api` | `auth`, the requests | `"delete" value "{" auth-request-block "}"` |  | A request of the login, sent in order with the others; it has no name. |
| `header` | `api` | `auth`, the headers | `"header" data-name "=" value` | required | A header the login gives every request that names it. |
| `header` | `api` | `auth-request`, the request lines | `"header" data-name "=" value` |  | A header of the request. |
| `signed` | `api` | `auth-request`, the request lines | `"signed" "by" name "." signer "(" [ signer-argument { "," signer-argument } ] ")"` | once | The signer of the request of the login, wherever it goes: called before each attempt, it adds the headers that sign the request, after every other header. |
| `body` | `api` | `auth-request`, the request lines | `"body" ( "form" \| "text" ) value` | once; not with `part` | The body of a post or a put: a form or a text, filled in once. |
| `part` | `api` | `auth-request`, the request lines | `"part" data-name [ "file" value ] "=" value [ "charset" string ]` | not with `body` | A part of a multipart body; the parts of a request make one body. |
| `retry` | `api` | `auth-request`, the request lines | `"retry" "while" number "every" duration` | once | Sends a get again after the wait while its answer has the status, with no limit; a fetch without a status is not sent again by it. |
| `accept` | `api` | `auth-request`, the request lines | `"accept" code { "," code } [ "when" query "is" string { "," string } ]` | without it: `200` | The answers that pass: the status codes, whatever the body, or, with when, those whose body gives one of the values; a fetch without a status passes. |
| `next` | `api` | `auth-request`, the next and expires lines | `"next" name "=" query [ ( "+" \| "-" ) number ]` |  | A value of the login, read from the response of its request; the requests after it and the login's headers see it. |
<!-- end generated takes -->

## Codes

The codes dc gives when it checks a text:

<!-- generated codes -->
| Code | What is wrong |
|---|---|
| `model.duplicate-auth` | Two logins with the same name. |
| `model.duplicate-next` | Two next lines of one login with the same name. |
| `check.unknown-auth` | A request, or a request of a login, names a login the specification does not have. |
| `check.not-for-host` | A request whose URL, as its text says, goes to an origin its login is not for. |
| `check.not-an-origin` | An origin a login lists with for that is not one. |
| `auth.missing-line` | An oauth login without its client id, or with two. |
| `auth.client-proof` | An oauth login with no proof of its client (certificate, key, secret or tls), with two, or with one its grant cannot use: a JWT bearer grant is signed with a certificate or a key. |
| `auth.duplicate-claim` | Two claim lines of one login with the same name. |
| `auth.reserved-claim` | A claim that dc sets itself (iss, aud, iat, exp, jti), or scope or resource, which have lines of their own. |
| `auth.claim-not-here` | A claim line in a login whose grant is not jwt bearer: only a JWT bearer grant has claims of the text's. |
| `auth.not-an-issuer` | An issuer, written in full, that is not https://, a host, an optional port and path, with no query and no fragment. |
| `auth.tls-bundle` | bind tls without client tls, or with a source whose certificate is not the bundle of client tls: the resource server would not see the certificate the token is bound to. |
| `auth.fapi-grant` | A login under profile fapi 2 whose grant FAPI 2.0 does not allow: client credentials, refresh token or authorization code. |
| `auth.fapi-client-proof` | A login under profile fapi 2 whose client proves itself with a shared secret: FAPI 2.0 takes client key, client certificate or client tls. |
| `auth.fapi-unbound` | A login under profile fapi 2 whose token is not bound: FAPI 2.0 needs bind dpop or bind tls. |
| `auth.audience-unsigned` | audience token endpoint in a login that signs nothing: its client proves itself with client secret or client tls. |
| `auth.audience-fapi` | audience token endpoint in a login under profile fapi 2: FAPI 2.0 takes the issuer as the audience of what a client signs. |
| `auth.cycle` | Logins that use each other in a ring. |
| `auth.not-a-journey` | A login from or through a name that is not a journey in a browser of the specification. |
| `auth.not-for-grant` | A redirect or level line in a login whose grant is not authorization code, or a login of the authorization code grant without its redirect. |
| `auth.not-a-redirect` | A redirect URI, written in full, that dc cannot catch in the browser: not https://, or http:// to a loopback host, with a host and no fragment. |
| `auth.redirect-query` | A redirect URI, written in full, whose query names state, code, iss or error, which the issuer's answer adds to it: dc could not tell the client's own from the answer's. |
| `auth.journey-taken` | A journey that a login of the authorization code grant goes through, and that another login goes through or is from: it gives one login its session. |
<!-- end generated codes -->

A run fails at its start or while it runs when a login cannot be made. Its message is `The login 'name' failed` with
the cause, and these causes have codes of their own:

| Code | What happened |
|---|---|
| `address.refused` | An endpoint of the metadata is on a loopback, private or link-local address the operator does not allow. |
| `login.expired` | The session of a login from a journey, or of the authorization code grant, ended; such a login never runs again in the run. |
| `journey.origin-not-allowed` | The authorization endpoint of a login of the authorization code grant has an origin that `data.collector.journey.allowed-origins` does not list. |
| `journey.not-encrypted` | A login from or through a journey runs to a topic that is not encrypted. |
| `journey.no-session` | A journey ended its steps in the browser and left a login from it no cookie for its origins. |
