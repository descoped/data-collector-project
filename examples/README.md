# Examples

Ready-made setups for running the Data Collector server with Docker Compose, and real-world specifications to run on
it. The `Makefile` drives both: it starts a setup, submits a specification, and checks the server.

- [Requirements](#requirements)
- [Setups](#setups)
- [Profiles](#profiles)
- [Specifications](#specifications)
- [Make targets](#make-targets)

For how the server is configured, see [Administration](../docs/administration.md). For the text of a specification, see
[Specification language](../docs/language/README.md).

## Requirements

- Docker with Compose v2.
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

Run `make` to list every target. Run only one setup at a time: they all use port 9990.

## Setups

| Setup | Compose file | Content is written to | Notes |
|---|---|---|---|
| Filesystem | `docker-compose-filesystem.yml` | `target/avro/` in this folder | The simplest setup for trying dc. |
| Filesystem with encryption | `docker-compose-filesystem-secrets.yml` | `target/avro/` | Content is encrypted. Its key and salt are the files `profile/filesystem-secrets/secrets/key` and `salt`, mounted read-only on `/secrets` and read with the secrets-client provider `mounted`; the start targets create them with random values the first time (ignored by Git). For a client certificate bundle from Google Secret Manager, copy `profile/filesystem-secrets/conf/application-override.properties.sample` to `application-override.properties`, fill it in, and copy the file `gcloud auth application-default login` writes to `profile/filesystem-secrets/certs/application_default_credentials.json`. |
| PostgreSQL | `docker-compose-postgres.yml` | PostgreSQL 18 (`rdc` database, port 15432) | Also starts adminer (port 8980), Prometheus (9090) and Grafana (3000). |
| Google Cloud Storage | `docker-compose-gcs.yml` | A GCS bucket | Copy `profile/gcs/conf/application.properties.sample` to `application.properties`, set `gcs.bucket-name`, and put the service account key in `certs/gcs-secret/gcs_sa_test.json`. |
| Amazon S3 | `docker-compose-s3.yml` | An S3 bucket | Copy `profile/s3/conf/application.properties.sample` to `application.properties` and set `s3.bucket-name` and `s3.region`. Start it from a shell with AWS credentials in `AWS_ACCESS_KEY_ID`, `AWS_SECRET_ACCESS_KEY` and `AWS_SESSION_TOKEN`, which the compose file passes on. |

Each compose file mounts `profile/<profile>/conf` as `/conf` and `certs/` as `/certs`, except the setup with
encryption, which mounts `profile/filesystem-secrets/certs` as `/certs` and `profile/filesystem-secrets/secrets` as
`/secrets`, and raises the container's locked-memory limit (`ulimits: memlock`), as the secrets client locks the
memory that holds the key and salt. The two filesystem setups also
pass `-Dlog4j2.configurationFile=/conf/log4j2.xml` in `JAVA_TOOL_OPTIONS`, which logs at `INFO`.

## Profiles

`profile/<name>/conf/application.properties` is the server's configuration for a setup. An
`application-override.properties` next to it (ignored by Git) overrides single keys.

| Profile | Rawdata provider | Notes |
|---|---|---|
| `filesystem` | `filesystem` | Avro segments under `/target/avro`. |
| `filesystem-secrets` | `filesystem` | Content encrypted, with the key and salt from mounted files (`rawdata.encryption.*`); optionally a client certificate bundle from Google Secret Manager (`data.collector.sslBundle.*`, in `application-override.properties`). |
| `postgres` | `postgres` | `init-db-and-user.sql` creates the `rdc` user and database the first time the database container starts. `docker-postgres-init-db.bash` runs it again by hand. `application-sample_moveit.properties` is a template for the MoveIt specification. |
| `gcs` | `gcs` | A sample only; see the table above. |
| `s3` | `s3` | A sample only; see the table above. |

## Specifications

`specs/` holds specifications for real APIs, in the [specification language](../docs/language/README.md),
the text the server takes as the body of `PUT /tasks`. The tests run each of them: core's golden runs replay every one
against a recording, and the server checks that each is valid.

| Specification | Source | Needs |
|---|---|---|
| `enhetsregisteret-test-spec.dc` | Brønnøysundregistrene, Enhetsregisteret (public) | Nothing: a good first run |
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
| `moveit-test-spec.dc` | A MoveIt Automation server | Credentials in `application-override.properties` |

These APIs require an agreement with their owners, except the Enhetsregisteret ones.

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
