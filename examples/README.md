# Examples

Ready-made setups for running the Data Collector server with Docker Compose, and real-world specifications to run on
it. The `Makefile` drives the setups of APIs: it starts a setup, submits a specification, and checks the server. The
[crawl through a browser](#a-crawl-through-a-browser) and the [journey through a browser](#a-journey-through-a-browser)
are run with Docker Compose alone.

- [Requirements](#requirements)
- [Setups](#setups)
- [A crawl through a browser](#a-crawl-through-a-browser)
- [A journey through a browser](#a-journey-through-a-browser)
- [Profiles](#profiles)
- [Specifications](#specifications)
- [Make targets](#make-targets)

For how the server is configured, see [Configuration](../docs/user/configuration.md). For the text of a specification, see
[Specification language](../docs/language/README.md).

## Requirements

- Docker with Compose v2.23 or later (Prometheus gets the server's token as a Compose secret from the environment,
  which `make` sets).
- An image of the server. Each setup has two sets of targets:
  - targets ending in `-dev` use a local image, `data-collector:dev` (the debug image), built from this repository
    with `make build-data-collector-dev-image` (JDK 27);
  - the others use the released image, `descoped/data-collector:latest`, from Docker Hub.
- Client certificates in `certs/`, for the specifications that use business SSL. Each bundle is a directory of its
  own, and `certs/` is ignored by Git:

  ```
  certs/
  ├── ske-test-certs/
  │   ├── secret.properties
  │   ├── testauth-key.pem
  │   └── testauth-public.pem
  └── toll-test-certs/
      ├── secret.properties
      ├── testauthcert-key.pem
      └── testauthcert-public.pem
  ```

The server runs in the container as user 10001. On Linux, the folder a setup writes to, `target/`, must be writable for
that user (or for group 0) before the setup starts: `mkdir -p target && sudo chown 10001 target`. On Docker Desktop,
bind mounts are writable from the container.

Run `make` to list every target. Run only one setup at a time: they all use port 9990. Every port is published on this
machine's loopback address only.

## Setups

| Setup | Compose file | Content is written to | Notes |
|---|---|---|---|
| Filesystem | `docker-compose-filesystem.yml` | `target/avro/` in this folder | The simplest setup for trying dc. |
| Filesystem with encryption | `docker-compose-filesystem-secrets.yml` | `target/avro/` | Content is encrypted. Its key is the file `profile/filesystem-secrets/secrets/content-key`, mounted read-only on `/secrets` and read with the secrets-client provider `mounted`; the start targets create it with 32 random bytes the first time (ignored by Git). For a client certificate bundle from Google Secret Manager, copy `profile/filesystem-secrets/conf/application-override.properties.sample` to `application-override.properties`, fill it in, and copy the file `gcloud auth application-default login` writes to `profile/filesystem-secrets/certs/application_default_credentials.json`. |
| PostgreSQL | `docker-compose-postgres.yml` | PostgreSQL 18 (`rdc` database, port 15432) | Also starts adminer (port 8980), Prometheus (9090) and Grafana (3000). |
| Google Cloud Storage | `docker-compose-gcs.yml` | A GCS bucket | Copy `profile/gcs/conf/application.properties.sample` to `application.properties`, set `gcs.bucket-name`, and put the service account key in `certs/gcs-secret/gcs_sa_test.json`. |
| Amazon S3 | `docker-compose-s3.yml` | An S3 bucket | Copy `profile/s3/conf/application.properties.sample` to `application.properties` and set `s3.bucket-name` and `s3.region`. Start it from a shell with AWS credentials in `AWS_ACCESS_KEY_ID`, `AWS_SECRET_ACCESS_KEY` and `AWS_SESSION_TOKEN`, which the compose file passes on. |

Each compose file mounts `profile/<profile>/conf` as `/conf` and `certs/` as `/certs`, except the setup with
encryption, which mounts `profile/filesystem-secrets/certs` as `/certs` and `profile/filesystem-secrets/secrets` as
`/secrets`, and raises the container's locked-memory limit (`ulimits: memlock`), as the secrets client locks the
memory that holds the key. The two filesystem setups also
pass `-Dlog4j2.configurationFile=/conf/log4j2.xml` in `JAVA_TOOL_OPTIONS`, which logs at `INFO`.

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

## Profiles

`profile/<name>/conf/application.properties` is the server's configuration for a setup. An
`application-override.properties` next to it (ignored by Git) overrides single keys.

| Profile | Rawdata provider | Notes |
|---|---|---|
| `filesystem` | `filesystem` | Avro segments under `/target/avro`. |
| `filesystem-secrets` | `filesystem` | Content encrypted, with the key from a mounted file (`rawdata.encryption.*`); optionally a client certificate bundle from Google Secret Manager (`data.collector.sslBundle.*`, in `application-override.properties`). |
| `postgres` | `postgres` | `init-db-and-user.sql` creates the `rdc` user and database the first time the database container starts. `docker-postgres-init-db.bash` runs it again by hand. `application-sample_moveit.properties` is a template for the MoveIt specification. |
| `gcs` | `gcs` | A sample only; see the table above. |
| `s3` | `s3` | A sample only; see the table above. |

## Specifications

`specs/` holds specifications for real APIs, in the [specification language](../docs/language/README.md),
the text the server takes as the body of `PUT /tasks`. The tests run each of them: core's golden runs replay every one
against a recording, and the server checks that each is valid.

| Specification | Source | Needs |
|---|---|---|
| `enhetsregisteret-test-spec.dc` | Brønnøysundregistrene, Enhetsregisteret (public) | Nothing: a good first run, with the task setting `limit` (`make collect-enheter-test` sets 499); without it the task fails after 10 000 organisations, where the API stops paging |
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
| `moveit-test-spec.dc` | A MoveIt Automation server | The settings of `profile/postgres/conf/application-sample_moveit.properties` in `application-override.properties`, and the password as a file in a folder you mount on `/secrets/dc` |
| `html-list-spec.dc` | An HTML list of books at `books.example.test`, a made-up host: read with `css` | A site of your own in its place |
| `site-crawl-spec.dc` | A crawl of `www.example.test` and its file server, made-up hosts | A site of your own in its place ([Crawling a site](../docs/user/crawling.md)) |

These APIs require an agreement with their owners, except the Enhetsregisteret ones. A specification with an `oauth`
login also needs the settings it reads, each as `spec.<name>` in the configuration, and the operator's binding of its
certificate bundle to the issuer (`data.collector.credentials.<bundle>.issuers`);
`profile/filesystem-secrets/conf/application-override.properties.sample` shows both.

## Make targets

**Lifecycle:** for a setup `<s>` (`filesystem`, `postgres`, `gcs`, `s3`):

| Target | Description |
|---|---|
| `start-<s>` / `start-<s>-dev` | Start in the background |
| `start-<s>-with-console` | Start in the foreground (`filesystem` and `postgres`) |
| `start-filesystem-using-secrets-with-console` | Start the filesystem setup with encryption, in the foreground |
| `tail-<s>` / `tail-<s>-dev` | Follow the logs |
| `stop-<s>` / `stop-<s>-dev` | Stop. `stop-filesystem` also removes anonymous volumes. |
| `stop-<s>-clean` | Stop and remove the volumes (`postgres`, `gcs`, `s3`); for `postgres` this deletes the database |
| `remove-<s>` | Remove the stopped containers |
| `pull-<s>` | Pull the images |
| `open-postgres-adminer` | Open adminer in the browser |
| `build-data-collector-dev-image` | Build the server and `data-collector:dev` |
| `update-data-collector-dev-image` | Rebuild `data-collector:dev` without building the server again |

**Specifications:** each one submits a specification with `PUT /tasks`. The targets are `collect-enheter-test`,
`collect-enheter-download`, `collect-freg-playground`, `collect-freg-konsument-test`,
`collect-freg-bulk-uttrekk-prod`, `collect-sirius-person-utkast` and `collect-sirius-person-fastsatt` (one text,
the event given as a parameter),
`collect-tvinn-test`, `collect-tvinn-api-test`, `collect-altinn-test` and `collect-moveit-test`.

**Server:**

| Target | Description |
|---|---|
| `list-tasks` | `GET /tasks` |
| `cancel-task` | Prints the `DELETE /tasks/<id>` command to run |
| `health`, `health-all`, `health-alive`, `health-ready` | The health endpoints |

The content written to rawdata topics can be read with
[rawdata-client](https://github.com/descoped/rawdata-client-project) and the provider settings in the profile.
