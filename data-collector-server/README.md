# Data Collector Server

The server runs specifications as tasks over HTTP (`PUT /tasks`). It also checks topics with an integrity check (LMDB),
and copies a checked topic to a new one (recovery). This module also builds the Docker image.

JPMS module: `io.descoped.dc.server`. Part of [Data Collector](../README.md); built and released with the whole
repository.

## Files

| File | Purpose |
|---|---|
| `Dockerfile` | The image in three variants (regular, distroless, debug): Temurin 27 linked with `jlink` on distroless Debian 13, `linux/amd64` and `linux/arm64`, JMX off |
| `docker/java.args` | The arguments of `java`, the image's entrypoint |
| `docker/check.args` | The arguments of `java` for the image's check of specification files (`CheckSpecifications`) |
| `docker/SplitModulePath.java` | Splits the jars into module path and class path at image build |
| `docker/application-defaults.properties` | The image's own defaults: the folder of the plug-ins, `/opt/dc/plugins` ([Adding plug-ins](../docs/user/operations.md#adding-plug-ins)) |
| `compose.yaml` | The stack for a developer's machine: the server, built from this checkout, and a Lightpanda for crawls; the topics as Avro files in `local/rawdata` |
| `compose.acme.yaml`, `compose.postgres.yaml`, `compose.encrypted.yaml`, `compose.metrics.yaml`, `compose.gcs.yaml`, `compose.s3.yaml` | The setups that change the stack: the stand-in for the Acme API of the documentation's examples, PostgreSQL 18 with Adminer, encrypted content, Prometheus and Grafana, a bucket of Google Cloud Storage or Amazon S3 |
| `compose/` | The configuration of Prometheus and Grafana of the setup `metrics` |
| `local/` | What the stack reads and writes on this machine: its token and content key, configuration, certificates and topics; made by `just token`, ignored by Git |

The recipes of the root's `justfile` drive them: `just up [setup...]`, `just down`, `just dev` (the server without
Docker), `just check` (specification files, in the image).

## Documentation

- [Getting started](../docs/user/getting-started.md): build the image, start it beside the Acme stand-in, run a
  specification
- [REST API](../docs/user/rest-api.md): every endpoint
- [Running dc](../docs/user/operations.md): configuration, the image, logging, metrics, Visual VM, client certificates,
  encryption, integrity check and recovery
