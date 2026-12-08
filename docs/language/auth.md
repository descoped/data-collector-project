# auth 1: logins

<!-- generated about -->
| | |
|---|---|
| Feature | `auth` |
| Version | 1 |
| Kind | domain |
| Uses line | `uses auth 1` |
| Builds on | `api`, `crawl` |
| JSON document | [`auth-1.json`](auth-1.json) |
<!-- end generated about -->

`auth` is the feature of logins: what gives a request the credentials a source asks for. A login is either **by
requests**, a block of requests the text writes that get a token, and the headers the token gives; or **`oauth`**, a
standard OAuth 2.0 login whose token dc gets itself and sends as `Authorization: Bearer`, or bound to a key of dc's
as `Authorization: DPoP`. A request or a feed of [`api`](api.md), and a crawl of [`crawl`](crawl.md), names the
login it uses with `auth name`. A text with a login names the feature: `uses api 1, auth 1, ...`.

`auth` builds on `api` and `crawl`: the block of a login by requests takes `api`'s request words (`get`, `post`,
`header`, `body`, `next` and the others), which stay `api`'s, so a text with such a login names `api` too
([Words a feature takes](README.md#how-the-specs-are-governed)); and `auth` adds its own line `auth name` to the block of a
crawl. A crawl's login sends its session to the same origins as a request's: the origin of the source's URL and those
the login lists with `for`.

- [An example](#an-example)
- [Grammar](#grammar)
- [The rules of a text](#the-rules-of-a-text)
- [Logins by requests](#logins-by-requests)
- [OAuth logins](#oauth-logins): [discovery](#discovery), [the client](#the-client),
  [credentials bound to issuers](#credentials-bound-to-issuers), [the client credentials
  grant](#the-client-credentials-grant), [the JWT bearer grant](#the-jwt-bearer-grant), [the refresh token
  grant](#the-refresh-token-grant), [the authorization code grant](#the-authorization-code-grant), [signed
  JWTs](#signed-jwts), [the token request](#the-token-request),
  [attempts](#attempts), [the token](#the-token), [DPoP](#dpop), [certificate-bound tokens](#certificate-bound-tokens),
  [profile fapi 2](#profile-fapi-2), [the issuer's clock](#the-issuers-clock)
- [A login that uses another](#a-login-that-uses-another)
- [When a login runs, and renewal](#when-a-login-runs-and-renewal)
- [What a login sees, and its secrets](#what-a-login-sees-and-its-secrets)
- [Where its session goes](#where-its-session-goes)
- [Checks on the model](#checks-on-the-model)
- [Blocks and words](#blocks-and-words)
- [Codes](#codes)

## An example

Altinn 3's instances: Maskinporten gives a token by the JWT bearer grant, Altinn exchanges it for a token of its own,
and every request to Altinn carries that one.

```
specification ALTINN3-TEST "Collect Altinn 3 test" {
  uses api 1, auth 1, jq 1, regex 1
  topic "altinn3-test"
  parameter appId = setting 'ssb.altinn.appId'

  source "https://platform.tt02.altinn.no"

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

  feed pages "/storage/api/v1/instances?org=ssb&appId=${appId}&continuationToken=${token}" {
    auth altinn
    ...
  }
}
```

## Grammar

In the notation of [the core's grammar](core.md#grammar). `auth` adds a login to the core's `header`, and the line
`auth name` to `api`'s `request-line` and to `crawl`'s `crawl-line`, where it is the first line of a crawl:

```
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
           | "redirect" value
           | "scope" value
           | "level" value
           | "resource" value
           | "claim" data-name "=" value
           | "bind" ( "dpop" | "tls" )
           | "profile" "fapi" number
           | "for" value ;
```

`method`, `request-line`, `next`, `query` and `value` are `api`'s and the core's. In a request of a login, the
`request-line` is `api`'s (`header`, `signed by`, `body` or `part`, `retry`, `accept`) and `auth name`, the login it
uses; it has no `fetch with`. After `from` stands the id of a journey of [`journey`](journey.md): the login's session
is the cookies the journey's browser holds when its steps in the browser end
([A login from a journey](journey.md#a-login-from-a-journey)); its block, which it has only when it lists origins,
holds its `for` lines. After `through` stands the id of a journey too, in whose browser a person logs in
([The authorization code grant](#the-authorization-code-grant)).

## The rules of a text

The order of the grammar is a rule: the requests of a login by requests before its headers, its headers before its
`for` lines, and a request's lines before its `next` and `expires` lines; in an `oauth` login, `issuer` and the
`client` lines first, then `grant`, then `redirect`, `scope`, `level`, `resource` and `claim`, then `bind` and
`profile`, then `for` (`syntax.out-of-order`, read all the same).

**What a block must have, and what stands once.** A login by requests has at least one request and one `header`; a
request of a login at most one `auth` and one `expires`. An `oauth` login has its `issuer` and its `grant` once each
(`syntax.missing`, `syntax.repeated`), one `client id` (`auth.missing-line`) and one line of how its client proves
itself, `client certificate`, `client key`, `client secret` or `client tls` (`auth.client-proof`), at most one
`redirect`, one `scope`, one `level`, one `bind` and one `profile`, and each `claim` name once
(`auth.duplicate-claim`). A login of the authorization code grant has its `redirect`, and only it has a `redirect`
or a `level` (`auth.not-for-grant`). The version after
`profile fapi` is `2`, the one FAPI dc has (`syntax.unexpected` at another). A request, a feed or a crawl
has at most one `auth`, and in a crawl it is the first line. The [table of words](#words) says it for each word.

**The method words in a login.** In a login by requests, a method word that a value follows starts a request of the
login, which has no name: `post "/token" {`; it also closes a request of the login before it that misses its `}`.

**Conformance.** A word of `auth` needs `auth` on the `uses` line; a login by requests also needs `api`, whose words
its block takes (`spec.not-in-uses`, at the first such word). A specification with a login, or a request, a feed or a
crawl that names one, whose `uses` does not name `auth` is refused when dc checks it.

## Logins by requests

A login by requests says how a source lets a run in when it has no standard grant: the requests that get a token, and
the headers the token gives. A request that needs it names it with one line, `auth name`, and carries no token header
or parameter of its own.

```
parameter username = setting 'moveIt.server.username'
parameter password = secret 'moveIt.server.password'

auth moveit {
  post "/api/v1/token" {
    body text "grant_type=password&username=${username}&password=${password}"
    next token = jq '.access_token'
    expires after jq '.expires_in' seconds
  }
  header Authorization = "Bearer ${token}"
}

feed files(folderId) "/api/v1/folders/${folderId}/files?page=${page}" {
  auth moveit
  ...
}
```

- **What it is.** `auth name { ... }` is a header line of the specification. It has one or more requests, each a
  method and a URL without a name, with the lines a request function has (`header`, `signed by`, `body` or `part`,
  `retry`, `accept`) and the login it uses, if any (`auth`), then its `next` lines and at most one `expires`; then one
  or more `header` lines, which are what the login gives; then any number of `for` lines, the origins besides the
  source's that those headers may go to. A request names the login it uses with `auth name`, at most once; a function
  it calls uses a login only when it names one itself.
- **Its requests** run in order, each sent as a request function's is, with its attempts and its `accept`, and each
  goes where its URL says, the token endpoint often another host, and a secret it reads only to an origin the
  secret is bound to ([the core](core.md#values)), as a secret a header of the login reads goes only with the
  requests to such an origin: it carries its own lines alone (its headers, its
  body, its own `signed by`) and the session of the login it names, never the source's headers, the worker's or the
  source's signer. Where it sets none, dc adds its `User-Agent`, an `Accept` from what its `next`, `expires` and
  `accept ... when` read, and the deployment's `Accept-Language` ([The headers dc adds](api.md#the-headers-dc-adds)).
- **Expiry.** `expires after query seconds` reads, from the response of its request, how many seconds the login's
  headers hold, a whole or a decimal number, counted from the start of the login; of several, the earliest wins.
  Without `expires`, or with a time too long to count in milliseconds, the headers hold for the run, or until a `401`.
- **Cookies.** A `Set-Cookie` of an answer to one of the login's own requests, from one of the login's origins (the
  source's and its `for` lines), becomes part of its session: its later requests, and every request that uses the
  login, carry it in `Cookie`. A cookie goes where both its own rules (RFC 6265) and the login's origins allow, the
  stricter of the two: only to one of the login's origins; to the host that set it alone when it has no `Domain`, and
  else to the hosts of its `Domain` (a `Domain` the host that set it is not in drops it); only where its `Path`
  matches (without one, the directory of the request that set it); a `Secure` cookie only over `https`; never once it
  has ended (`Max-Age`, or `Expires`). A cookie of the same name, domain and path replaces the one before, and one that
  ends at once removes it. The earliest end of a cookie is an end of the session, as an `expires` is: the login runs
  again before it. The cookies are kept in memory for the run only, never stored and never logged: `Cookie` and
  `Set-Cookie` are masked wherever a run masks a secret header. A request that does not use the login carries none of
  its cookies, and dc keeps no cookie of any other answer. A redirect dc follows for one of the login's own requests
  ([Redirects](api.md#redirects)) keeps the `Set-Cookie` of each hop by the same rules, and each hop carries the
  cookies that go to its URL; a redirect of a request that uses the login carries its session only to the login's
  origins.

## OAuth logins

`auth name oauth { ... }` is a standard OAuth 2.0 login: the text names the authorization server, the client and how
the client proves itself, and dc makes the requests the standards say. `auth 1` has four grants: the client
credentials grant (RFC 6749 4.4), with any of the client's proofs, the JWT bearer grant (RFC 7523), as Maskinporten
takes it, the refresh token grant (RFC 6749 6), whose refresh token a person's approval gave earlier, and the
authorization code grant (RFC 6749 4.1), a person's login at the issuer in the browser of a journey. A token may be
bound to a key dc holds, by DPoP (RFC 9449) or by the client's certificate (RFC 8705), and a login may hold to the
FAPI 2.0 security profile:

```
auth maskinporten oauth {
  issuer "https://test.maskinporten.no/"
  client id setting 'ssb.ske.freg.clientId'
  client certificate "ssb-test-certs"
  grant jwt bearer
  scope "folkeregister:deling/svalbardregister folkeregister:deling/offentligmedhjemmel"
}

auth api oauth {
  issuer "https://login.example.org/tenant"
  client id "dc-collector"
  client key "example-signing-key"
  grant client credentials
  scope "read"
}

auth helseid oauth {
  issuer "https://helseid-sts.test.nhn.no"
  client id setting 'helseid.clientId'
  client key "helseid-signing-key"
  grant client credentials
  scope "nhn:example/read"
  bind dpop
  profile fapi 2
}
```

| Line | What it is |
|---|---|
| `issuer value` | The authorization server's issuer identifier: `https://`, a host, an optional port and path, no query and no fragment (`auth.not-an-issuer` when the text writes it whole and it is not one). Required. |
| `client id value` | The client's id. Required, once. Not a secret. |
| `client certificate "bundle"` | The client proves itself with a certificate bundle: its key signs, and its certificates go with what it signs (`x5c`). |
| `client key "name"` | The client proves itself with a private key in the worker's secrets provider: it signs, and its key id goes with what it signs (`kid`). |
| `client secret "name"` | The client proves itself with a shared secret in the worker's secrets provider, sent as HTTP Basic to the token endpoint, and nowhere else. Not with `grant jwt bearer`. |
| `client tls "bundle"` | The client proves itself with a certificate bundle in mutual TLS (RFC 8705 `tls_client_auth`). Not with `grant jwt bearer`. |
| `grant client credentials` | The client credentials grant of RFC 6749 4.4. |
| `grant jwt bearer` | The JWT bearer grant of RFC 7523, signed with a `client certificate` or a `client key`. |
| `grant refresh token "name"` | The refresh token grant of RFC 6749 6, with the refresh token in the worker's secrets provider under the name; one the issuer rotates is written back there ([The refresh token grant](#the-refresh-token-grant)). |
| `grant authorization code through name` | The authorization code grant of RFC 6749 4.1, with PAR and PKCE: a person logs in at the issuer in the browser of the journey of the name ([The authorization code grant](#the-authorization-code-grant)). |
| `redirect value` | The client's redirect URI, of the authorization code grant alone, which it requires: `https://`, or `http://` to a loopback host, no fragment (`auth.not-a-redirect`), and no `state`, `code`, `iss` or `error` in its query (`auth.redirect-query`). dc catches the navigation there in the browser; it serves nothing there. |
| `scope value` | The scope the token is asked for, its values separated by spaces. With `openid`, an authorization code grant requires an ID token. |
| `level value` | The level of the person's login, of the authorization code grant alone: dc asks for it (`acr_values`) and requires it in the ID token's `acr`, exactly. |
| `resource value` | A resource the token is for (RFC 8707). Any number. |
| `claim name = value` | A further claim of a JWT bearer grant, such as `consumer_org`. Never `iss`, `aud`, `iat`, `exp`, `jti`, `scope` or `resource` (`auth.reserved-claim`); never in a login of another grant (`auth.claim-not-here`). |
| `bind dpop` | The token is bound to a key dc makes for the run, and every request carries a proof of it ([DPoP](#dpop)). |
| `bind tls` | The token is bound to the certificate of `client tls`, which the source's `certificate` offers ([Certificate-bound tokens](#certificate-bound-tokens)). |
| `profile fapi 2` | The login holds to the FAPI 2.0 security profile ([Profile fapi 2](#profile-fapi-2)). |
| `for value` | An origin besides the source's that the session may go to. |

One `client` line of the four says how the client proves itself, required and once; a JWT bearer grant is signed, so
its line is `client certificate` or `client key` (`auth.client-proof`). The name of a key, a secret or a bundle is not
a secret: what it names is, and the text never holds it.

### Discovery

dc reads the issuer's metadata once for the run, before the first token request: RFC 8414's
`/.well-known/oauth-authorization-server`, which goes between the host and the path of the issuer
(`https://example.no/tenant` has it at `https://example.no/.well-known/oauth-authorization-server/tenant`); when that
is not there, answered `404` or `410`, OpenID Connect's `/.well-known/openid-configuration` after the issuer. Any
other failure of the first, after its attempts ([Attempts](#attempts)), a redirect among them, is the login's failure:
an issuer whose metadata could not be read is not taken for one without it.
The metadata's `issuer` must be the text's exactly, its trailing `/` too, or the login fails ("names another
issuer"). From it dc takes:

- `token_endpoint`, an `https` URL, where the token request goes; the text never names it, and it may be at
  another origin than the issuer: an assertion's `aud` binds it to the issuer, so an endpoint of another issuer cannot
  use it, and the session never goes to the token endpoint's origin unless the login lists it with `for`
  ([Where its session goes](#where-its-session-goes));
- `mtls_endpoint_aliases.token_endpoint` (RFC 8705), an `https` URL, where the token request of `client tls` goes when
  the metadata has one;
- `token_endpoint_auth_signing_alg_values_supported`, the algorithms the issuer takes for what dc signs
  ([Signed JWTs](#signed-jwts));
- `dpop_signing_alg_values_supported`, the algorithms the issuer takes for a DPoP proof ([DPoP](#dpop));
- `tls_client_certificate_bound_access_tokens`, whether the issuer binds tokens to certificates
  ([Certificate-bound tokens](#certificate-bound-tokens)).

The token endpoint, and its mTLS alias, are the metadata's, not the text's: on a host other than the issuer's they
pass dc's [address guard](../administration.md#redirects-and-the-address-guard) as any host the text does not write.
One on a private, loopback or link-local address (an issuer inside the deployment's network) is refused
(`address.refused`) unless the operator allows its address with `data.collector.http.allowed-addresses`; the
metadata request to the issuer's own host, which the text writes, passes.

### The client

- **`client certificate "bundle"`** names a certificate bundle the worker loaded (`data.collector.sslBundle.*` or its
  certificate directory, as a [business certificate](../administration.md)). Its private key signs; its certificates
  go with what it signs as `x5c`, each checked for validity.
- **`client key "name"`** names a private key in the worker's secrets provider (`data.collector.secrets.*`): a JWK
  (`RSA`, `EC` on P-256 or `OKP` Ed25519, with its private part; a shared key, `oct`, is refused) or PKCS#8, as PEM
  (`-----BEGIN PRIVATE KEY-----`) or DER. The key id that goes with what it signs (`kid`) is the JWK's `kid`, or else
  the key's JWK thumbprint (RFC 7638, SHA-256). An RSA key has 2048 bits or more. The key is read into guarded memory
  when it signs, and closed when the signature is made; dc never holds it in its heap longer.
- **`client secret "name"`** names a shared secret in the worker's secrets provider. It goes as
  `Authorization: Basic` (the client id and the secret, each form-encoded, RFC 6749 2.3.1) to the token endpoint, and
  nowhere else: never in the form (`client_secret_post`), never to the metadata, never to the source.
- **`client tls "bundle"`** names a certificate bundle the worker loaded; the token request goes through a client of
  the login's own that offers the bundle in the TLS handshake, to the issuer's mTLS alias when the metadata names one,
  with `client_id` in the form. The bundle's trust anchors are the ones the issuer's certificate is checked with.

### Credentials bound to issuers

The operator binds each credential, by the name the text gives it, to the issuers it may go to:
`data.collector.credentials.<name>.issuers`, the issuers separated by commas or spaces, each written as the login
writes it. At the start of a run, before anything is sent, every `oauth` login's credential, and its refresh token,
must be bound to its issuer; a login whose issuer is not among those of its credential, or whose credential has no binding at all, fails
the run ("is not bound to its issuer"), naming the login and the credential and never the issuer. So a text cannot
send a bundle, a key or a secret to an issuer the operator did not name, whatever it says.

```
data.collector.credentials.ssb-test-certs.issuers=https://test.maskinporten.no/
data.collector.credentials.example-signing-key.issuers=https://login.example.org/tenant
```

A login's credential is never a value: a name bound to issuers only cannot be read with `secret 'name'`. A secret a
text reads as a value, a password a login by requests sends among them, is bound to the origins of the requests it
may go into, `data.collector.credentials.<name>.origins` ([the core](core.md#values)):

```
data.collector.credentials.moveIt.server.password.origins=https://moveitapitest.ssb.no
```

### The client credentials grant

The token request is a form of `grant_type=client_credentials`, the `scope` (when there is one) and each `resource`,
and the client's proof:

| Proof | What the request carries |
|---|---|
| `client certificate`, `client key` | `client_assertion_type=urn:ietf:params:oauth:client-assertion-type:jwt-bearer` and `client_assertion`, a [signed JWT](#signed-jwts) (`private_key_jwt`, RFC 7523 2.2) |
| `client secret` | `Authorization: Basic`, nothing in the form |
| `client tls` | `client_id`, over mutual TLS with the bundle |

### The JWT bearer grant

The token request is a form of `grant_type=urn:ietf:params:oauth:grant-type:jwt-bearer` and `assertion`, a [signed
JWT](#signed-jwts) of `typ` `JWT` that holds the claims Digdir lists for Maskinporten, and no other:

| Claim | Value |
|---|---|
| `aud` | the issuer, one value |
| `iss` | the client id |
| `iat` | now |
| `exp` | 60 seconds after `iat`, within Maskinporten's 120 |
| `jti` | a random UUID |
| `scope` | the `scope` line, when there is one |
| `resource` | the `resource` lines: one a string, more an array |
| each `claim` | its value, as text |

The grant is the proof of the client: the request carries no other client authentication.

### The refresh token grant

`grant refresh token "name"` names a refresh token in the worker's secrets provider, which a person's approval gave
the client earlier (an authorization code flow outside dc). It is a credential as a key is: bound to the issuers it may
go to ([Credentials bound to issuers](#credentials-bound-to-issuers)), never a value, never in the text.

- **The request.** A form of `grant_type=refresh_token`, `refresh_token`, the `scope` (when there is one) and each
  `resource`, and the client's proof as for the client credentials grant: a client assertion, Basic, or mutual TLS. A
  refresh token always goes with the client's proof, never without (a client without a proof cannot be written).
- **Rotation.** An issuer that rotates refresh tokens (RFC 9700 4.14) answers with a new `refresh_token` and takes the
  old one never again; one that sees a used refresh token again revokes the grant. So, as soon as the token endpoint
  answers `2xx` with JSON, before anything else of the answer is checked, dc writes a `refresh_token` that differs
  from the one it sent to the worker's secrets provider, as a new version of the secret (`addVersion`), and a later
  renewal, of this run or another, reads it from there. Then the rest is checked: an answer that fails a check (a
  `token_type` the login does not ask for, no `access_token`, a bad `expires_in`) fails the login, its access token
  goes nowhere, and the new refresh token is kept. A write that fails fails the login and the run, and the new access
  token goes nowhere: the message says that the secret holds a used refresh token, which the issuer may refuse, and
  names the secret, never a value. The operator then gives the client a new refresh token.
- **Tried again only when it was not taken.** A refresh grant is sent again only after a `429` or a `503`, which a
  server gives before it processes a request, and waits at most 15 seconds between attempts; a `Retry-After` that asks
  for longer fails the login. No answer (a timeout, a connection that broke) or another `5xx` fails the login at once,
  since the issuer may have used the refresh token: the message says so and names the secret, never a value. When the
  issuer did rotate it, the secret holds a used refresh token, and the operator gives the client a new one.
- **A provider that can write.** Before anything is sent, the first run of a server that holds a refresh token reads
  it and writes it back as a new version, which proves that the provider can write it; a provider that cannot
  (`mounted`) refuses the run. It is proved once a server start for each provider and name: a later run writes no
  version. `safe-configuration` writes its file, `google-secret-manager` and `aws-secrets-manager` add a version; the
  role dc runs under needs the right to add one.
- **One renewal at a time.** A run holds its refresh tokens for as long as it runs: a task whose refresh token another
  running task of the server uses is refused at its start, before it sends anything. Several instances of dc that
  share a store of host state ([Several instances of dc on one host](../administration.md#several-instances-of-dc-on-one-host)) renew one refresh token one at a time:
  each renewal takes a lock in the store before it reads the refresh token, and gives it back once the rotated one is
  written. The lock is a record of its own, under a key of its own (`refresh-token ` and the SHA-256 of the secret's
  name), which holds no part of the token and is no host; its lease ends two minutes after it was last renewed, and
  the holder renews it every 40 seconds while its renewal runs, so an instance that stops holds it no longer than two
  minutes. Before each attempt at the token endpoint the renewal checks that it still holds the lock: one whose lease
  could not be renewed, or that another instance took, stops the renewal before it sends again, and fails the login.
  A renewal that cannot take its lock, the store failing or another instance holding it for three minutes, fails the
  login: it never goes ahead without it. On a store that is not shared, the hold of the run is the lock.

### The authorization code grant

`grant authorization code through name` is a person's login at the issuer (RFC 6749 4.1), in the browser of the journey
of the name ([`journey`](journey.md#a-login-through-a-journey)), with a pushed authorization request (RFC 9126) and
PKCE (RFC 7636), and its `redirect`, the client's registered redirect URI, which dc catches in the browser:

```
auth person oauth {
  issuer "https://helseid-sts.test.nhn.no"
  client id setting 'helseid.clientId'
  client key "helseid-signing-key"
  grant authorization code through login
  redirect "https://dc.example.org/callback"
  scope "openid nhn:example/read"
  level "idporten-loa-high"
  bind dpop
  profile fapi 2
}

journey login {
  fetch with browser(engine = 'chromium')
  wait for redirect up to 5m
  call records()
}
```

- **What the issuer must offer.** Its metadata names an `authorization_endpoint` and a
  `pushed_authorization_request_endpoint` (dc never puts its request in the browser), and its
  `code_challenge_methods_supported` lists `S256`; under `profile fapi 2` its
  `authorization_response_iss_parameter_supported` is `true`. An issuer that does not is refused before anything is
  sent to it, and so is one whose authorization endpoint is at an origin the operator does not allow the journey's
  browser (`data.collector.journey.allowed-origins`, `journey.origin-not-allowed`): the request is never pushed.
- **The pushed request.** dc makes a new state, nonce and PKCE verifier for the login (32 random bytes each, base64url)
  and posts `response_type=code`, the `client_id`, the `redirect_uri`, the `scope` (filled in once, here: it is what
  the ID token is required by, and the token requests after it do not repeat it), the `state`, the `nonce`, the
  `code_challenge` and `code_challenge_method=S256`, `acr_values` for a `level`, and each `resource` to the pushed
  authorization request endpoint (its `mtls_endpoint_aliases` for `client tls`), with the client's proof as for the
  client credentials grant and, under `bind dpop`, a DPoP proof, which binds the code to dc's key (RFC 9449 10). The
  answer must be `201` with a `request_uri` and an `expires_in`.
- **The browser.** The journey opens the issuer's `authorization_endpoint` with the `client_id` and the `request_uri`
  alone, where the person logs in; its last step in the browser, `wait for redirect`, waits until the issuer sends the
  browser to the redirect URI with the request's state, which the session catches before the request leaves the
  browser ([The session](journey.md#a-login-through-a-journey)). The journey's topic is encrypted.
- **The redirect.** Its `state` must be the request's, its `iss` (RFC 9207) the issuer exactly (required when the
  metadata says the issuer sends it, and under `profile fapi 2`), and it holds one `code` and no `error`; an `error`
  fails the login with its code, never its description.
- **The token request.** `grant_type=authorization_code`, the `code`, the `redirect_uri` and the `code_verifier`, with
  the client's proof and the DPoP proof, sent once: it is tried again only after a `429` or a `503`, as a code may have
  been used. The answer is checked as every token is ([The token](#the-token)).
- **The ID token.** With `openid` in the scope, or a `level`, the answer must have an `id_token`, and one it has is
  checked as OpenID Connect Core 3.1.3.7 and RFC 8725 say: a JWS signed with `RS256`, `RS384`, `RS512`, `PS256`,
  `PS384`, `PS512`, `ES256`, `ES384`, `ES512` or `EdDSA` (under `profile fapi 2` only `PS256`, `ES256` or `EdDSA`), one
  the metadata's `id_token_signing_alg_values_supported` lists when it lists some, never `none` or an HMAC; by a key of
  the issuer's `jwks_uri` that its `kid` names, read once again when none does, as the issuer may have changed its
  keys (a `jwk`, `jku`, `x5u` or `x5c` in the token is never read); `iss` the
  issuer, `aud` holding the client id, `azp` the client id when there are several audiences or it has one; `exp` not
  past and `iat` not ahead, within 10 seconds; `nonce` the request's; `acr` the `level`; a `sub`; and `at_hash`, when
  it has one, the access token's. A failure names the check, never a claim.
- **Once in a run.** A person was needed, and is not here again: the login is never run again in the run. A
  `refresh_token` the issuer gives is held in guarded memory for the run alone, never written anywhere, and renews the
  token when it ends or a request is answered `401` (a refresh grant, tried again only after a `429` or a `503`; one
  the issuer rotates replaces the one held); without one, the login fails with `login.expired` when its token ends,
  and a later run resumes from the pages this run committed.

### Signed JWTs

What dc signs, a JWT bearer grant or a client assertion, holds `iat` now, `exp` 60 seconds after it and `jti` a new
random UUID, so none is ever sent twice; a client assertion (`typ` `client-authentication+jwt`) holds `iss` and `sub`
the client id and `aud` the issuer, one value. Its header holds `alg`, `typ`, and `x5c` for a `client certificate` or
`kid` for a `client key`. Each value is filled in over the parameters of the specification, as every value is.

The algorithm is the key's, never `none` and never an HMAC: an RSA key signs with `PS256`, `RS256`, `RS384` or
`RS512`, an EC key on P-256 with `ES256`, an Ed25519 key with `EdDSA`; a JWK that names its `alg` signs with that
one only. Of those, dc takes the first, in that order, that the issuer's
`token_endpoint_auth_signing_alg_values_supported` lists. **When the issuer's metadata names no
`token_endpoint_auth_signing_alg_values_supported`, an RSA key signs with `RS256`**, which every issuer takes, never
`PS256`, though `PS256` comes first when the issuer lists both; a key of another kind signs with its one algorithm.
An issuer that takes none of the key's fails the login before anything is signed.

### The token request

The form is encoded strictly, as `application/x-www-form-urlencoded` says, each name and value URL-encoded (a `:` as
`%3A`): `grant_type=urn%3Aietf%3Aparams%3Aoauth%3Agrant-type%3Ajwt-bearer&assertion=<the JWT>` for the JWT bearer
grant. An answer that is not tried again ([Attempts](#attempts)) is final:

- **A redirect** (`3xx`) fails the login: dc follows none, and sends the request nowhere else.
- **An error** (`4xx`) fails the login with its status and its OAuth `error` code ("refused it: 400 invalid_grant").
  dc logs the status, the code and the `error_description`, with every value the request sent masked out of it (the
  grant, the assertion, the client secret and its Basic header, each as `****`); the description never reaches the
  run's failure.

### Attempts

dc's own requests of an `oauth` login, to the metadata and to the token endpoint, are tried at most 3 times. One is
tried again only after a `429`, a `5xx` other than `501`, or a failure without an answer (a timeout, a refused
connection); it waits as every request to a busy host does, its `Retry-After` or else the back-off
([Limits](api.md#limits)), and needs the host's retry budget. Any other answer fails it at once: a refused grant (a
`400`) is final. A refresh grant is tried again only after a `429` or a `503` ([The refresh token
grant](#the-refresh-token-grant)). Each attempt at the token endpoint signs a grant or a client assertion of its own, with a new `jti`
and `iat`, so a token endpoint never gets the same one twice. When the attempts are spent the login has failed, for
the rest of the run.

Besides what the grant needs, these requests send `Accept: application/json`, dc's `User-Agent` and, when the
deployment names languages, `Accept-Language` ([The headers dc adds](api.md#the-headers-dc-adds)).

### The token

The answer must be a JSON object whose `token_type` is `Bearer` (in any case), or `DPoP` under `bind dpop`, and
whose `access_token` is not empty; `expires_in`, when it is there, is how many seconds the token holds from the start
of the login. The session of the login is one header, `Authorization: Bearer <the token>`, or `Authorization: DPoP
<the token>` and a proof under `bind dpop`, which dc sets: the text writes no header for it. dc never decodes the
token. A token whose type is not the one the login asks for fails the login: under `bind dpop`, a `Bearer` token is
one the issuer did not bind, and goes nowhere.

### DPoP

`bind dpop` binds the token to a key dc holds (RFC 9449), so a token that leaks is of no use without the key.

- **The key.** An EC key on P-256, made in memory at the login's first run, for the run, and used for the run's
  every renewal; never exported, written, stored or logged. A proof is signed with `ES256`. Under `profile fapi 2`, or
  when the issuer's metadata lists `dpop_signing_alg_values_supported`, the issuer must take `ES256`, or the login
  fails before anything is sent.
- **A proof for every request and every attempt.** Each request the login's session goes with, and each token request,
  carries a new proof in the `DPoP` header: a JWT of `typ` `dpop+jwt`, its header holding the public key (`jwk`), its
  claims a new random `jti`, `iat` now, `htm` the method, `htu` the URL without its query and fragment, `ath` the
  SHA-256 of the access token for a request to a resource, and `nonce` when the origin gave one. A request sent again,
  after a `503` or a `401`, carries a new proof; none is cached or sent twice.
- **Nonces.** A server may ask for a nonce of its own in the proofs (RFC 9449 8 and 9): the token endpoint answers
  `400` with `error` `use_dpop_nonce` and the nonce in `DPoP-Nonce`, a resource `401` with `use_dpop_nonce` in
  `WWW-Authenticate` and the nonce. dc keeps the nonce for that origin and sends the request again once, with a new
  proof that carries it; that is no renewal of the login and no attempt. A `DPoP-Nonce` on any other answer replaces
  the nonce of its origin.
- **Where it goes.** `Authorization: DPoP <the token>` and the proof go only where the session goes
  ([Where its session goes](#where-its-session-goes)), and the token request's proof to the token endpoint.
- **Never shown.** `DPoP` is masked wherever a run masks a secret header, as `Authorization` is; a dry run shows
  `DPoP: ****` and makes no proof.

### Certificate-bound tokens

`bind tls` binds the token to the client's certificate (RFC 8705 3): the token request goes with `client tls`, so the
login's line of its client is `client tls "bundle"`, and the requests that use the token offer the same certificate in
the TLS handshake, so the source's `certificate` names the same bundle (`auth.tls-bundle` otherwise). The issuer's
metadata must say `tls_client_certificate_bound_access_tokens` `true`, or the login fails before the token request: an
issuer that does not bind the token would give one that works without the certificate. The token is `Bearer`; the
resource server checks the certificate of the connection against the token.

### Profile fapi 2

`profile fapi 2` holds the login to the FAPI 2.0 Security Profile, for the client credentials, the refresh token and
the authorization code grants. dc checks it in three places:

- **Before the run**, on the model: the grant is `client credentials`, `refresh token` or `authorization code`, never
  `jwt bearer`
  (`auth.fapi-grant`); the client proves itself with a key (`client key`, `client certificate`) or mutual TLS
  (`client tls`), never a shared secret (`auth.fapi-client-proof`); the token is bound, `bind dpop` or `bind tls`
  (`auth.fapi-unbound`); the issuer is an issuer identifier (`auth.not-an-issuer`).
- **At the start of the run**, before anything is signed or sent: the issuer's metadata came over TLS 1.2 or 1.3; the
  client's key is an RSA key of 2048 bits or more, an EC key of 224 bits or more, or Ed25519 (dc takes only P-256 and
  RSA of 2048 bits anyway); what dc signs is signed with `PS256`, `ES256` or `EdDSA`, one the issuer's
  `token_endpoint_auth_signing_alg_values_supported` lists (never `RS256`, and never by default); under `bind dpop`
  the issuer's `dpop_signing_alg_values_supported` lists `ES256`; under `bind tls` the metadata says it binds tokens to
  certificates; for the authorization code grant the issuer offers PAR, PKCE with `S256` and the `iss` of RFC 9207.
- **On every answer** of the issuer, the metadata, the pushed authorization request endpoint, the token endpoint and
  the `jwks_uri`: it came over TLS 1.2 or 1.3; an ID token is signed with `PS256`, `ES256` or `EdDSA`.

**Which issuers pass.** The shape of HelseID (Norsk helsenett) passes: `client key` (`private_key_jwt`, signed with
`PS256` or `ES256`), `grant client credentials`, `bind dpop`, its server's DPoP nonce, over TLS 1.2 or 1.3. The shapes
dc's examples use for Maskinporten are refused: a JWT bearer grant (`auth.fapi-grant`) whose token is not bound
(`auth.fapi-unbound`); and so is the shape of an ID-porten or other client with a client secret
(`auth.fapi-client-proof`) and a token that is not bound. Such a login is written without `profile fapi 2`; the
profile is a promise a text makes, which dc holds it to, and not a judgement of the issuer.

### The issuer's clock

What dc signs holds `iat` and `exp` from dc's clock, and an issuer refuses a grant from a clock too far from its own.
When the `Date` of an answer of the issuer, its metadata or its token endpoint, is more than 10 seconds off dc's clock
(Maskinporten's limit), dc warns once a run, naming the login and how many seconds; the login goes on.

## A login that uses another

A request of a login by requests may name another login with `auth`: it is sent with that login's session, which runs
first. The Altinn exchange above sends Maskinporten's token to Altinn. A login may use another, never one that uses it:
logins that use each other in a ring, or a login that uses itself, are refused (`auth.cycle`).

## When a login runs, and renewal

- **Before the first request that uses it**, once for the run; every request that uses it is sent with its session.
  Several requests that need it at once wait for one login: a login runs one at a time, never twice at once. A run
  that resumes runs its logins again.
- **Before its session ends.** A login runs again before the next request that uses it when less of its time is left
  than a tenth of it or 30 seconds, whichever is less, so that no request goes out with a token that ends on the way: a
  token of an hour is renewed after 59 minutes 30 seconds, one of 3 seconds after 2.7.
- **When a cookie ends.** The earliest end of a cookie of a login by requests ends its session as an `expires` does.
- **A person's login runs once.** A login of the authorization code grant runs when its journey ends its steps in the
  browser, and never again: its renewal is a refresh grant with the refresh token the run holds, or `login.expired`
  ([The authorization code grant](#the-authorization-code-grant)).
- **On a 401.** A request that uses a login and is answered `401`, which neither its `accept` nor its `retry while`
  takes, and is no request for a DPoP nonce ([DPoP](#dpop)), runs the login again and is sent again once with the new session; that is not one of its attempts. The
  requests that got the `401` with the same session wait for one new login. A second `401` is the request's failure,
  at once, with no more attempts.
- **A login that fails fails the run**: its requests failed (after their attempts), the metadata could not be read
  (after its attempts) or named another issuer, its credential was not bound to its issuer, the token endpoint refused the token request, redirected it or
  failed every attempt, the token was not of the type the login asks for, a rotated refresh token could not be
  written, a check of `bind` or `profile fapi 2` failed, a query or a header of it failed, or a renewal failed.
  The run's failure is "The login 'name' failed" with the cause; the request that needed it is not sent.

## What a login sees, and its secrets

- **What it sees.** The parameters of the specification only, never a name of the request that uses it. A request of
  a login by requests sees the `next` values of the requests before it, a `next` and an `expires` those of its own
  request before it too, and the headers all of them. A `next` of a login is set only inside it: no function sees it.
  The [variable check](api.md#a-variable-that-is-not-set) checks a login's reads in that scope.
- **Its values are secret.** The `next` values of a login, the grant, the client assertion, the client secret, the
  refresh token, the DPoP key and its proofs, the cookies, the token and the headers a login gives never
  reach a log, an exception message, the health output, a manifest or a dry run's answer: every header a login gives
  (`Authorization` of an `oauth` login, and `DPoP` under `bind dpop`), `Cookie` and `Set-Cookie`, and every header its
  own requests fill in (a string with a `${...}`, a
  setting, a secret or a call), is masked wherever a run masks a secret header, whatever its name
  ([Masking](../administration.md#secrets-in-logs-messages-and-health)). A login writes nothing to the stream.
- **In a dry run** no login runs: a request that uses one is made with each header of its login as `****`, and names
  its login.

## Where its session goes

A login's session goes to the origin of the source's URL and to each origin its `for` lines name, no further: a
request that names the login and goes elsewhere fails before it is sent ([Where credentials go](api.md#where-credentials-go)).
An `oauth` login's own requests go where the issuer's own metadata says, which must be `https`: the metadata
request to the issuer's host with nothing of the client's, and the token request, with the grant or the client's
proof, to the token endpoint the metadata names, which may be at another origin; an assertion's `aud` binds it to the
issuer. The session goes to the token endpoint's origin only when the login lists it with `for`. A credential goes
only to an issuer the operator bound it to ([Credentials bound to issuers](#credentials-bound-to-issuers)).

## Checks on the model

Besides `api`'s [checks](api.md#checks-on-the-model), which check a request of a login as a request function's:

- a request, a feed or a request of a login that names a login the specification does not have
  (`check.unknown-auth`), or whose URL, as its text says, goes to an origin its login is not for
  (`check.not-for-host`);
- a `for` line written whole that is not an origin (`check.not-an-origin`);
- logins that use each other in a ring (`auth.cycle`, at the first of them);
- a login from or through a name that is not a journey of the specification (`auth.not-a-journey`), and a journey a
  login of the authorization code grant goes through that another login goes through or is from
  (`auth.journey-taken`);
- a `redirect` or a `level` in a login whose grant is not `authorization code`, or a login of that grant without its
  `redirect` (`auth.not-for-grant`), a redirect URI written whole that dc cannot catch (`auth.not-a-redirect`), and
  one whose query names `state`, `code`, `iss` or `error`, which the issuer's answer adds (`auth.redirect-query`);
- a `claim` that dc sets itself, or `scope` or `resource` (`auth.reserved-claim`), or a `claim` in a login whose
  grant is not `jwt bearer` (`auth.claim-not-here`);
- a JWT bearer grant whose client line is `client secret` or `client tls`, which cannot sign it
  (`auth.client-proof`);
- an issuer written whole that is not an issuer identifier (`auth.not-an-issuer`);
- `bind tls` whose client line is not `client tls`, or whose bundle the source's `certificate` does not name
  (`auth.tls-bundle`);
- under `profile fapi 2`, a grant FAPI 2.0 does not take (`auth.fapi-grant`), a client secret
  (`auth.fapi-client-proof`), or no `bind` (`auth.fapi-unbound`).

## Blocks and words

### Blocks

<!-- generated blocks -->
| Block | What it is | Its lines, in order | Has one at least of |
|---|---|---|---|
| `auth` | A login by requests: its requests, at least one, then the headers it gives, then the origins beside the source's that those headers may go to. | the requests, then the headers, then the origins | a request |
| `auth-request` | The lines of a request of a login, the login it uses among them, then the values it reads and when its headers expire. | the request lines, then the next and expires lines |  |
| `oauth` | A standard OAuth 2.0 login: the issuer and the client, the grant, what the grant asks for, how its token is bound and the profile it meets, then the origins beside the source's that its session may go to. | the issuer and the client, then the grant, then what the grant asks for, then the binding and the profile, then the origins |  |
| `auth-from` | The origins beside the source's whose cookies of the journey's session the login takes, and that its session may go to. | the origins |  |
<!-- end generated blocks -->

### Words

<!-- generated words -->
| Word | Stands in | Written | Rules | Meaning |
|---|---|---|---|---|
| `auth` | `specification`, the headers | `"auth" name ( "{" auth-block "}" \| "oauth" "{" oauth-block "}" \| "from" name [ "{" auth-from-block "}" ] )` |  | A login: by requests, a block of the requests that get a token and the headers the token gives, with the cookies its own responses set; oauth, a standard OAuth 2.0 login whose token dc gets and sends as Authorization: Bearer, or as DPoP with a new proof for each request, by a grant dc makes alone or by a person's login in a journey's browser; or from a journey, whose session is the cookies the journey's browser holds when its browser steps end, read once and kept as a login by requests keeps its own. Its session goes only to the origin of the source's URL and to those the login lists. |
| `auth` | `request`, the request lines | `"auth" name` | once | The login whose session the request sends; the request goes to the origin of the source's URL or to one the login lists. |
| `auth` | `feed`, the request lines | `"auth" name` | once | The login whose session the request sends; the request goes to the origin of the source's URL or to one the login lists. |
| `auth` | `crawl`, the login | `"auth" name` | once | The login whose session every request of the crawl sends, robots.txt and sitemaps too, where it goes to the origin of the source's URL or to one the login lists. |
| `for` | `auth`, the origins | `"for" value` |  | An origin beside the source's that the login's session may go to; a request that names the login and goes to any other origin fails before it is sent. |
| `auth` | `auth-request`, the request lines | `"auth" name` | once | The login whose session this request of a login sends: a login may use another, never one that uses it; the request goes to the origin of the source's URL or to one that login lists. |
| `expires` | `auth-request`, the next and expires lines | `"expires" "after" query "seconds"` | once | How long the login's headers hold, read from the response; dc renews them a little before that, and the login runs again. |
| `issuer` | `oauth`, the issuer and the client | `"issuer" value` | required; once | The authorization server: dc reads its metadata (RFC 8414, else OpenID Connect discovery), requires the metadata's issuer to be this one exactly, and takes the token endpoint from it. |
| `client` | `oauth`, the issuer and the client | `"client" ( "id" value \| "certificate" string \| "key" string \| "secret" string \| "tls" string )` |  | The client: its id, once and required, and how it proves itself, once: certificate, the bundle whose key signs and whose certificates go with what it signs (x5c); key, a private key that signs, its key id with what it signs (kid); secret, a shared secret, sent as HTTP Basic to the token endpoint only; tls, mutual TLS with the bundle at the issuer's endpoints. The operator binds each credential to the issuers it may go to. |
| `grant` | `oauth`, the grant | `"grant" ( "jwt" "bearer" \| "client" "credentials" \| "refresh" "token" string \| "authorization" "code" "through" name )` | required; once | How the login gets its token: jwt bearer, the JWT bearer grant of RFC 7523, a JWT dc signs with the client's key or certificate and posts as the grant, with only iss (the client id), aud (the issuer), iat, exp (60 seconds after), jti, scope, resource and the claim lines; or client credentials, the grant of RFC 6749 4.4, the client proving itself with its client line: a signed assertion (private\_key\_jwt) for key and certificate, HTTP Basic for secret, mutual TLS for tls; or refresh token, the grant of RFC 6749 6 with the refresh token the worker's secrets provider holds under the name, the client proving itself as for client credentials, and a refresh token the issuer rotates written back before the new access token is used; or authorization code, the grant of RFC 6749 4.1 with a pushed authorization request (RFC 9126) and PKCE (RFC 7636): a person logs in at the issuer in the browser of the journey, dc catches the issuer's redirect there before it leaves the browser, checks its state and iss (RFC 9207), exchanges the code, the client proving itself as for client credentials, and checks the ID token; it is never run again in a run, and a refresh token it gives is held in guarded memory for the run alone. |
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
| `next` | `api` | `auth-request`, the next and expires lines | `"next" name "=" query` |  | A value of the login, read from the response of its request; the requests after it and the login's headers see it. |
<!-- end generated takes -->

## Codes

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
| `auth.cycle` | Logins that use each other in a ring. |
| `auth.not-a-journey` | A login from or through a name that is not a journey of the specification. |
| `auth.not-for-grant` | A redirect or level line in a login whose grant is not authorization code, or a login of the authorization code grant without its redirect. |
| `auth.not-a-redirect` | A redirect URI, written in full, that dc cannot catch in the browser: not https://, or http:// to a loopback host, with a host and no fragment. |
| `auth.redirect-query` | A redirect URI, written in full, whose query names state, code, iss or error, which the issuer's answer adds to it: dc could not tell the client's own from the answer's. |
| `auth.journey-taken` | A journey that a login of the authorization code grant goes through, and that another login goes through or is from: it gives one login its session. |
<!-- end generated codes -->
