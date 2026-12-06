# auth 1: logins

<!-- generated about -->
| | |
|---|---|
| Feature | `auth` |
| Version | 1 |
| Kind | domain |
| Uses line | `uses auth 1` |
| Builds on | `api` |
| JSON document | [`auth-1.json`](auth-1.json) |
<!-- end generated about -->

`auth` is the feature of logins: what gives a request the credentials a source asks for. A login is either **by
requests**, a block of requests the text writes that get a token, and the headers the token gives; or **`oauth`**, a
standard OAuth 2.0 login whose token dc gets itself and sends as `Authorization: Bearer`. A request or a feed of
[`api`](api.md) names the login it uses with `auth name`. A text with a login names the feature: `uses api 1, auth 1,
...`.

`auth` builds on `api`: the block of a login by requests takes `api`'s request words (`get`, `post`, `header`,
`body`, `next` and the others), which stay `api`'s, so a text with such a login names `api` too
([Words a feature takes](README.md#words-a-feature-takes)).

- [An example](#an-example)
- [Grammar](#grammar)
- [The rules of a text](#the-rules-of-a-text)
- [Logins by requests](#logins-by-requests)
- [OAuth logins](#oauth-logins): [discovery](#discovery), [the JWT bearer grant](#the-jwt-bearer-grant),
  [attempts](#attempts), [the token](#the-token)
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
`auth name` to `api`'s `request-line`:

```
header     = login ;
request-line
           = "auth" name ;
login      = "auth" name "{" login-request { login-request } "header" data-name "=" value
             { "header" data-name "=" value } { "for" value } "}"
           | "auth" name "oauth" "{" { oauth-line } "}" ;
login-request
           = method value "{" { request-line } { login-step } "}" ;
login-step = next | "expires" "after" query "seconds" ;
oauth-line = "issuer" value
           | "client" ( "id" value | "certificate" string )
           | "grant" "jwt" "bearer"
           | "scope" value
           | "resource" value
           | "claim" data-name "=" value
           | "for" value ;
```

`method`, `request-line`, `next`, `query` and `value` are `api`'s and the core's. In a request of a login, the
`request-line` is `api`'s (`header`, `signed by`, `body` or `part`, `retry`, `accept`) and `auth name`, the login it
uses; it has no `fetch with`.

## The rules of a text

The order of the grammar is a rule: the requests of a login by requests before its headers, its headers before its
`for` lines, and a request's lines before its `next` and `expires` lines; in an `oauth` login, `issuer` and the
`client` lines first, then `grant`, then `scope`, `resource` and `claim`, then `for` (`syntax.out-of-order`, read all
the same).

**What a block must have, and what stands once.** A login by requests has at least one request and one `header`; a
request of a login at most one `auth` and one `expires`. An `oauth` login has its `issuer` and its `grant` once each
(`syntax.missing`, `syntax.repeated`), one `client id` (`auth.missing-line`) and one `client certificate`
(`auth.client-proof`), at most one `scope`, and each `claim` name once (`auth.duplicate-claim`). A request or a feed
has at most one `auth`. The [table of words](#words) says it for each word.

**The method words in a login.** In a login by requests, a method word that a value follows starts a request of the
login, which has no name: `post "/token" {`; it also closes a request of the login before it that misses its `}`.

**Conformance.** A word of `auth` needs `auth` on the `uses` line; a login by requests also needs `api`, whose words
its block takes (`spec.not-in-uses`, at the first such word). A specification with a login, or a request that names
one, whose `uses` does not name `auth` is refused when dc checks it.

## Logins by requests

A login by requests says how a source lets a run in when it has no standard grant: the requests that get a token, and
the headers the token gives. A request that needs it names it with one line, `auth name`, and carries no token header
or parameter of its own.

```
parameter username = setting 'moveIt.server.username'
parameter password = setting 'moveIt.server.password'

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
  goes where its URL says, the token endpoint often another host: it carries its own lines alone (its headers, its
  body, its own `signed by`) and the session of the login it names, never the source's headers, the worker's or the
  source's signer.
- **Expiry.** `expires after query seconds` reads, from the response of its request, how many seconds the login's
  headers hold, a whole or a decimal number, counted from the start of the login; of several, the earliest wins.
  Without `expires`, or with a time too long to count in milliseconds, the headers hold for the run, or until a `401`.

## OAuth logins

`auth name oauth { ... }` is a standard OAuth 2.0 login: the text names the authorization server and the client, and
dc makes the requests the standard says. In `auth 1` the grant is the JWT bearer grant (RFC 7523), as Maskinporten
takes it:

```
auth maskinporten oauth {
  issuer "https://test.maskinporten.no/"
  client id setting 'ssb.ske.freg.clientId'
  client certificate "ssb-test-certs"
  grant jwt bearer
  scope "folkeregister:deling/svalbardregister folkeregister:deling/offentligmedhjemmel"
}
```

| Line | What it is |
|---|---|
| `issuer value` | The authorization server's issuer identifier: `https://`, a host, an optional port and path, no query and no fragment (`auth.not-an-issuer` when the text writes it whole and it is not one). Required. |
| `client id value` | The client's id. Required, once. Not a secret. |
| `client certificate "bundle"` | How the client proves itself: the certificate bundle whose key signs the grant and whose certificates the grant's header holds (`x5c`). Required, once. |
| `grant jwt bearer` | The JWT bearer grant of RFC 7523. Required. |
| `scope value` | The scope the token is asked for, its values separated by spaces. |
| `resource value` | A resource the token is for (RFC 8707). Any number. |
| `claim name = value` | A further claim of the grant, such as `consumer_org`. Never `iss`, `aud`, `iat`, `exp`, `jti`, `scope` or `resource` (`auth.reserved-claim`). |
| `for value` | An origin besides the source's that the session may go to. |

### Discovery

dc reads the issuer's metadata once for the run, before the first grant: RFC 8414's
`/.well-known/oauth-authorization-server`, which goes between the host and the path of the issuer
(`https://example.no/tenant` has it at `https://example.no/.well-known/oauth-authorization-server/tenant`); only when
that is not there, answered `404` or `410`, OpenID Connect's `/.well-known/openid-configuration` after the issuer. Any
other failure of the first, after its attempts ([Attempts](#attempts)), is the login's failure: an issuer whose
metadata could not be read is not taken for one without it. The metadata's `issuer` must be the text's exactly, its
trailing `/` too, or the login fails ("names another issuer"); its `token_endpoint`, an `https` URL, is where the grant
goes. The text never names the token endpoint.

**The token endpoint may be at another origin than the issuer.** The grant goes to the `https` `token_endpoint` that
the issuer's own metadata names (RFC 8414), wherever that is; the grant's `aud` binds it to the issuer, so an endpoint
of another issuer cannot use it. The session never goes to the token endpoint's origin unless the login lists it with
`for` ([Where its session goes](#where-its-session-goes)).

### The JWT bearer grant

dc signs a JWT with RS256 and the key of the `client certificate` bundle; its header holds `alg`, `x5c` (the bundle's
certificates, each checked for validity) and `typ`. It holds the claims Digdir lists for Maskinporten, and no other:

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

Each value is filled in over the parameters of the specification, as every value is. The grant is posted to the token
endpoint as a form encoded strictly, as `application/x-www-form-urlencoded` says:
`grant_type=urn%3Aietf%3Aparams%3Aoauth%3Agrant-type%3Ajwt-bearer&assertion=<the JWT>`, with no other client
authentication: the grant is the proof of the client.

### Attempts

dc's own requests of an `oauth` login, to the metadata and to the token endpoint, are tried at most 3 times. One is
tried again only after a `429`, a `5xx` other than `501`, or a failure without an answer (a timeout, a refused
connection); it waits as every request to a busy host does, its `Retry-After` or else the back-off
([Limits](api.md#limits)), and needs the host's retry budget. Any other answer fails it at once: a refused grant (a
`400`) is final. Each attempt at the token endpoint signs a grant of its own, with a new `jti` and `iat`, so a token
endpoint never gets the same grant twice. When the attempts are spent the login has failed, for the rest of the run.

### The token

The answer must be a JSON object whose `token_type` is `Bearer` (in any case) and whose `access_token` is not empty;
`expires_in`, when it is there, is how many seconds the token holds from the start of the login. The session of the
login is one header, `Authorization: Bearer <the token>`, which dc sets: the text writes no header for it. dc never
decodes the token.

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
- **On a 401.** A request that uses a login and is answered `401`, which neither its `accept` nor its `retry while`
  takes, runs the login again and is sent again once with the new session; that is not one of its attempts. The
  requests that got the `401` with the same session wait for one new login. A second `401` is the request's failure,
  at once, with no more attempts.
- **A login that fails fails the run**: its requests failed (after their attempts), the metadata could not be read
  (after its attempts) or named another issuer, the token endpoint refused the grant or failed every attempt, a query or a header of it failed, or a renewal failed.
  The run's failure is "The login 'name' failed" with the cause; the request that needed it is not sent.

## What a login sees, and its secrets

- **What it sees.** The parameters of the specification only, never a name of the request that uses it. A request of
  a login by requests sees the `next` values of the requests before it, a `next` and an `expires` those of its own
  request before it too, and the headers all of them. A `next` of a login is set only inside it: no function sees it.
  The [variable check](api.md#a-variable-that-is-not-set) checks a login's reads in that scope.
- **Its values are secret.** The `next` values of a login, the grant, the token and the headers a login gives never
  reach a log, an exception message, the health output, a manifest or a dry run's answer: every header a login gives
  (`Authorization` of an `oauth` login), and every header its own requests fill in (a string with a `${...}`, a setting
  or a call), is masked wherever a run masks a secret header, whatever its name
  ([Masking](../administration.md#secrets-in-logs-messages-and-health)). A login writes nothing to the stream.
- **In a dry run** no login runs: a request that uses one is made with each header of its login as `****`, and names
  its login.

## Where its session goes

A login's session goes to the origin of the source's URL and to each origin its `for` lines name, no further: a
request that names the login and goes elsewhere fails before it is sent ([Where credentials go](api.md#where-credentials-go)).
An `oauth` login's own requests go with nothing but the grant: the metadata request to the issuer's host, and the
grant to the `https` token endpoint the metadata names, which may be at another origin; the grant's `aud` binds it to
the issuer. The session goes to the token endpoint's origin only when the login lists it with `for`.

## Checks on the model

Besides `api`'s [checks](api.md#checks-on-the-model), which check a request of a login as a request function's:

- a request, a feed or a request of a login that names a login the specification does not have
  (`check.unknown-auth`), or whose URL, as its text says, goes to an origin its login is not for
  (`check.not-for-host`);
- a `for` line written whole that is not an origin (`check.not-an-origin`);
- logins that use each other in a ring (`auth.cycle`, at the first of them);
- a `claim` that dc sets itself, or `scope` or `resource` (`auth.reserved-claim`);
- an issuer written whole that is not an issuer identifier (`auth.not-an-issuer`).

## Blocks and words

### Blocks

<!-- generated blocks -->
| Block | What it is | Its lines, in order | Has one at least of |
|---|---|---|---|
| `auth` | A login by requests: its requests, at least one, then the headers it gives, then the origins beside the source's that those headers may go to. | the requests, then the headers, then the origins | a request |
| `auth-request` | The lines of a request of a login, the login it uses among them, then the values it reads and when its headers expire. | the request lines, then the next and expires lines |  |
| `oauth` | A standard OAuth 2.0 login: the issuer and the client, the grant, what the grant asks for, then the origins beside the source's that its session may go to. | the issuer and the client, then the grant, then what the grant asks for, then the origins |  |
<!-- end generated blocks -->

### Words

<!-- generated words -->
| Word | Stands in | Written | Rules | Meaning |
|---|---|---|---|---|
| `auth` | `specification`, the headers | `"auth" name ( "{" auth-block "}" \| "oauth" "{" oauth-block "}" )` |  | A login: by requests, a block of the requests that get a token and the headers the token gives; or oauth, a standard OAuth 2.0 login whose token dc gets and sends as Authorization: Bearer. Its session goes only to the origin of the source's URL and to those the login lists. |
| `auth` | `request`, the request lines | `"auth" name` | once | The login whose session the request sends; the request goes to the origin of the source's URL or to one the login lists. |
| `auth` | `feed`, the request lines | `"auth" name` | once | The login whose session the request sends; the request goes to the origin of the source's URL or to one the login lists. |
| `for` | `auth`, the origins | `"for" value` |  | An origin beside the source's that the login's session may go to; a request that names the login and goes to any other origin fails before it is sent. |
| `auth` | `auth-request`, the request lines | `"auth" name` | once | The login whose session this request of a login sends: a login may use another, never one that uses it; the request goes to the origin of the source's URL or to one that login lists. |
| `expires` | `auth-request`, the next and expires lines | `"expires" "after" query "seconds"` | once | How long the login's headers hold, read from the response; dc renews them a little before that, and the login runs again. |
| `issuer` | `oauth`, the issuer and the client | `"issuer" value` | required; once | The authorization server: dc reads its metadata (RFC 8414, else OpenID Connect discovery), requires the metadata's issuer to be this one exactly, and takes the token endpoint from it. |
| `client` | `oauth`, the issuer and the client | `"client" ( "id" value \| "certificate" string )` |  | The client: its id, once and required, and how it proves itself, once: certificate, the bundle whose key signs the grant and whose certificates its header holds (x5c). |
| `grant` | `oauth`, the grant | `"grant" "jwt" "bearer"` | required; once | How the login gets its token: jwt bearer, the JWT bearer grant of RFC 7523, a JWT dc signs with the client's key and posts as the grant, with only iss (the client id), aud (the issuer), iat, exp (60 seconds after), jti, scope, resource and the claim lines. |
| `scope` | `oauth`, what the grant asks for | `"scope" value` | once | The scope the login asks for: in a JWT bearer grant, its scope claim. |
| `resource` | `oauth`, what the grant asks for | `"resource" value` |  | A resource the token is for (RFC 8707): in a JWT bearer grant, its resource claim. |
| `claim` | `oauth`, what the grant asks for | `"claim" data-name "=" value` |  | A further claim of the grant, such as consumer\_org; never one dc sets, nor scope or resource. |
| `for` | `oauth`, the origins | `"for" value` |  | An origin beside the source's that the login's session may go to; a request that names the login and goes to any other origin fails before it is sent. |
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
| `auth.client-proof` | An oauth login with no client certificate, or with two. |
| `auth.duplicate-claim` | Two claim lines of one login with the same name. |
| `auth.reserved-claim` | A claim that dc sets itself (iss, aud, iat, exp, jti), or scope or resource, which have lines of their own. |
| `auth.not-an-issuer` | An issuer, written in full, that is not https://, a host, an optional port and path, with no query and no fragment. |
| `auth.cycle` | Logins that use each other in a ring. |
<!-- end generated codes -->
