# Examples

Real-world specifications, and two setups that show what runs beside dc: a crawl through a browser and a journey
through a browser. The server itself, with its setups for PostgreSQL, encryption, metrics and buckets, is started from
the root of the repository with [`just up`](../docs/user/operations.md#the-stack).

- [A crawl through a browser](#a-crawl-through-a-browser)
- [A journey through a browser](#a-journey-through-a-browser)
- [Specifications](#specifications)

For how the server is configured, see [Configuration](../docs/user/configuration.md). For the text of a specification, see
[Specification language](../docs/language/README.md).

## A crawl through a browser

[`compose/crawl`](compose/crawl/compose.yaml) crawls a small site of its own through a headless browser: dc built from
this repository, two [Lightpanda](https://lightpanda.io) browsers of 5 pages each, the site in
[`compose/crawl/site`](compose/crawl/site), and a one-time container that submits [`crawl.dc`](compose/crawl/crawl.dc)
and shows what was collected. It needs JDK 27 and Docker with Compose v2; [the crawl guide](../docs/user/crawling.md)
says how to write a crawl.

```sh
# from the root of the repository: the jars of the server, which the image is made of
./mvnw -pl data-collector-server -am clean package -DskipTests

cd examples/compose/crawl
(mkdir -p secrets && openssl rand -hex 32 > secrets/bearer-token && chmod 755 secrets && chmod 644 secrets/bearer-token)   # once: the token dc requires, readable by its container
docker compose up --build
```

The crawl takes a few seconds. The container `crawl` then prints one line for each URL, and ends; the others run until
Ctrl-C:

```
outcome  kind  found    url
stored   html  start    http://site/
stored   html  link     http://site/about.html
stored   html  sitemap  http://site/archive.html
stored   pdf   link     http://site/files/guide.pdf
gone     -     link     http://site/gone.html
stored   html  link     http://site/news/first.html
stored   html  link     http://site/news/second.html
```

The two news pages are there only because the browser ran the front page's script, which makes their links. The site
also links to a folder that its `robots.txt` closes and to another site, and neither is fetched.

```sh
docker compose run --rm --no-deps crawl show     # the list again
docker compose exec dc ls -R /rawdata/files      # each message of the topic as files: record, document, manifest
docker compose logs site                         # what the site was asked
docker compose down -v                           # stop, and delete what was collected
```

The topics are kept in the volume `rawdata`, so `docker compose up` again collects nothing new: the crawl of the topic
`demo-site` has ended. To crawl again, `docker compose down -v` first. A crawl of your own is submitted to
`127.0.0.1:9990` with the token in `secrets/bearer-token` ([Run it](../docs/user/crawling.md#running-stopping-and-resuming)); `DC_PORT` sets
another port, and `CRAWL_NET` another prefix than `10.231.77` for the network when that one is taken. To crawl a site
on the internet, take `--block-cidrs` out of [`compose.yaml`](compose/crawl/compose.yaml)
([why](../docs/user/crawling.md#a-site-on-a-private-network)).

Each browser is a service of its own, not a replica of one: dc counts the pages of each by its URL, and Lightpanda
takes a connection only under the name it was started with.

## A journey through a browser

[`compose/journey`](compose/journey/compose.yaml) is the setup of a [journey](../docs/language/journey.md), a login
through a browser: dc built from this repository, a Chromium (`chromedp/headless-shell`) on a network of its own that
reaches nothing but the egress proxy, the proxy (Squid), which lets the browser reach the site alone and refuses
loopback, private, link-local, shared and metadata addresses, and a site to log in to, with
[`journey.dc`](compose/journey/journey.dc), which chooses an account, types the password from the secret
`demo.password`, logs in, stores the accounts on the page the browser ends on, and reads the transactions with the
session's cookie. The one-time container `journey` shows what the proxy lets the browser reach, then runs `journey.dc`
as a task of dc. The topic is encrypted, as a journey that types a secret or gives a login its session requires: the
one-time container `secrets` makes its key once, and the password the journey types, in
the volume `secrets`, which dc reads with the secrets provider `mounted`. The typed password is bound to the origin
`http://site` (`data.collector.credentials.demo.password.origins`), and dc allows the browser that origin alone
(`data.collector.journey.allowed-origins`, both in
[`conf/application.properties`](compose/journey/conf/application.properties)). The login page's password field is
required, so the browser sends the form only once the password is typed.

```sh
# from the root of the repository: the jars of the server, which the image is made of
./mvnw -pl data-collector-server -am clean package -DskipTests

cd examples/compose/journey
(mkdir -p secrets && openssl rand -hex 32 > secrets/bearer-token && chmod 755 secrets && chmod 644 secrets/bearer-token)   # once: the token dc requires, readable by its container
docker compose up --build
```

The container `journey` prints, and ends; the others run until Ctrl-C:

```
What the browser reaches through the proxy:
  http://site/login.html                        200
  http://example.com/                           403
  http://169.254.169.254/latest/meta-data/      403
  http://dc:9990/health                         403
  http://127.0.0.1:9222/json/version            403
  http://site/ without the proxy                000
(200: let through; 403: refused by the proxy; 000: no way there)

The journey has started.
The task has ended: COMPLETED.
What the site was asked, the transactions with the session's cookie: docker compose logs site
```

The browser is used once: dc closes it when a session ends, and Docker starts a fresh one (`restart: always`). To let
the browser reach a site of your own, add its host to [`egress/allowed-hosts`](compose/journey/egress/allowed-hosts),
with its identity provider's, its origin to the journey's text, and both origins to
`data.collector.journey.allowed-origins`; for sites on the internet alone, take the
`acl site_address` line and `!site_address` out of [`egress/squid.conf`](compose/journey/egress/squid.conf), so no
private address is let through. `docker compose down -v` stops it and deletes what was collected.

## Specifications

`specs/` holds specifications for real APIs, in the [specification language](../docs/language/README.md),
the text the server takes as the body of `PUT /tasks`. The tests run each of them: core's golden runs replay every one
against a recording, and the server checks that each is valid.

| Specification | Source | Needs |
|---|---|---|
| `enhetsregisteret-test-spec.dc` | Brønnøysundregistrene, Enhetsregisteret (public) | Nothing: a good first run, with the task setting `limit` (`just run examples/specs/enhetsregisteret-test-spec.dc limit=499`); without it the task fails after 10 000 organisations, where the API stops paging |
| `enhetsregisteret-updates-spec.dc` | Enhetsregisteret updates (public) | Nothing |
| `enhetsregisteret-download-spec.dc` | Enhetsregisteret full download (public, large) | Nothing |
| `ske-freg-playground-spec.dc` | Skatteetaten, Folkeregisteret playground | Business SSL (`ske-test-certs`) |
| `ske-freg-konsument-test-spec.dc` | Skatteetaten, Folkeregisteret consumer test | Business SSL (`ske-test-certs`) |
| `ske-freg-bulk-uttrekk-spec.dc` | Skatteetaten, Folkeregisteret bulk extract | Business SSL (`ske-p12-certs`) |
| `ske-freg-brsv-bulk-uttrekk-spec.dc`, `ske-freg-brsv-konsument-test-spec.dc` | Skatteetaten, Folkeregisteret (Svalbard) | Maskinporten, an `oauth` login whose grant a business certificate signs (`ske-p12-certs`, `ssb-test-certs`) |
| `ske-sirius-person-spec.dc` | Skatteetaten, Sirius: the event `utkast` by default, `fastsatt` with `PUT /tasks?event=fastsatt` | Business SSL (`ske-test-certs`) |
| `toll-tvinn-test-spec.dc` | Tolletaten, Tvinn | Maskinporten, an `oauth` login whose grant a business certificate signs (`ssb-test-certs`) |
| `toll-tvinn-api-test-spec.dc` | Tolletaten, Tvinn | Business SSL (`toll-test-certs`) |
| `altinn3-test-spec.dc` | Altinn 3 | Maskinporten, an `oauth` login whose grant a business certificate signs (`ssb-test-certs`) |
| `moveit-test-spec.dc` | A MoveIt Automation server | The settings below, and the password as the file `local/secrets/specs/moveIt.server.password` |
| `html-list-spec.dc` | An HTML list of books at `books.example.test`, a made-up host: read with `css` | A site of your own in its place |
| `extract-job-spec.dc` | The customer register of Acme at `api.acme.example.com`, a made-up host: read through an extract job | A register of your own in its place |
| `site-crawl-spec.dc` | A crawl of `www.example.test` and its file server, made-up hosts | A site of your own in its place ([Crawling a site](../docs/user/crawling.md)) |

These APIs require an agreement with their owners, except the Enhetsregisteret ones. A specification with an `oauth`
login also needs the settings it reads, each as `spec.<name>` in the configuration, and the operator's binding of its
certificate bundle to the issuer (`data.collector.credentials.<bundle>.issuers`).

Their configuration goes in `data-collector-server/local/conf/application.properties`, which the stack mounts on
`/conf` (`just restart` reads it again), and their client certificates in `data-collector-server/local/certs`, one
folder for each bundle (`ske-test-certs/` with its `secret.properties` and PEM files, and so on), mounted on `/certs`.
A specification with an `oauth` login and a bundle from Google Secret Manager, its certificate chain and key in PEM
(a `.p12` is converted once, as [Security](../docs/user/security.md#a-pkcs12-archive) shows):

```properties
spec.maskinporten.clientId=
spec.ssb.altinn.appId=

# The bundle, read with your own login: the file `gcloud auth application-default login` writes, copied to
# local/certs. On Google Cloud, the metadata server instead (data.collector.sslBundle.secrets.credentials=metadata).
# A service-account key file is refused.
data.collector.sslBundle.secrets.provider=google-secret-manager
data.collector.sslBundle.secrets.project-id=
data.collector.sslBundle.secrets.credentials-path=/certs/application_default_credentials.json
data.collector.sslBundle.name=ssb-test-certs
data.collector.sslBundle.publicCertificate=ssb-test-certificate
data.collector.sslBundle.privateCertificate=ssb-test-private-key

# The issuers the bundle may go to; without this line it goes to none
data.collector.credentials.ssb-test-certs.issuers=https://test.maskinporten.no/
```

The MoveIt specification reads its user name as a setting and its password as a secret, from the files of
`local/secrets/specs`, which the stack mounts on `/secrets`; the file holds the password exactly, without a final line break
(`printf '%s' "$password" > data-collector-server/local/secrets/specs/moveIt.server.password`):

```properties
spec.moveIt.server.url=https://moveitapitest.ssb.no
spec.moveIt.server.username=
data.collector.secrets.provider=mounted
data.collector.secrets.mounted.directory=/secrets
# The password goes only to the MoveIt server
data.collector.credentials.moveIt.server.password.origins=https://moveitapitest.ssb.no
```

The content written to rawdata topics can be read with
[rawdata-client](https://github.com/descoped/rawdata-client-project) and the provider settings of the stack.
