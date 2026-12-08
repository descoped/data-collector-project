# Getting started

This guide takes you through a first run of the Data Collector server: build it, start it, run a specification against
a public API, follow the task, and check the topic it wrote. It ends with pointers to using dc as a library.

- [What you need](#what-you-need)
- [1. Build the server](#1-build-the-server)
- [2. Start the server](#2-start-the-server)
- [3. Run a specification](#3-run-a-specification)
- [4. Check the topic](#4-check-the-topic)
- [5. Stop the server](#5-stop-the-server)
- [Next steps](#next-steps)

## What you need

- JDK 27. The Maven Wrapper (`./mvnw`) downloads Maven itself.
- Docker with Compose v2, for the image and the `examples/` setups.
- Network access to `https://data.brreg.no`, the public API the example specification reads.

All commands below start from the root of the repository unless they say otherwise.

## 1. Build the server

The server image is built from the jars Maven puts in `data-collector-server/target`. Build the server module and the
modules it depends on; `package` also copies the server's runtime dependencies to `target/dependency`:

```sh
./mvnw -pl data-collector-server -am clean package -DskipTests
```

Then build an image from `data-collector-server/Dockerfile`. It has three variants (regular, distroless and debug; see
[Administration: the Docker image](administration.md#the-docker-image)). The `examples/` Makefile targets that end in
`-dev` use the tag `data-collector:dev`, the debug image, so build that one:

```sh
docker build -t data-collector:dev --target debug data-collector-server
```

`data-collector-server/build-dev.sh` runs both steps, and `make build-data-collector-dev-image` in `examples/` does the
same. No image turns JMX remote on; `data-collector-server/run-dev.sh` runs the dev image with it on, on this machine
only. See [Administration: metrics and profiling](administration.md#metrics-and-profiling).

### Without Docker

`data-collector-server/build-and-run.sh` builds the server with Maven, splits the jars into a module path and a class
path, and starts the server in the foreground on port 9990:

```sh
cd data-collector-server
./build-and-run.sh
```

The server requires a bearer token here too. The script gives it the secret file `examples/.dc-secrets/bearer-token`,
which it makes the first time, as the `examples/` Makefile does, unless the environment names one
(`DC_http.authentication.bearer.secret`). Send the `curl` commands of sections 3 and 4 from `examples/` in another
shell, after `export DC_TOKEN="$(cat .dc-secrets/bearer-token)"`.

No `/conf` directory is read on a typical workstation, so the server runs with the defaults on its class path:
`content.stream.connector=rawdata` and `rawdata.client.provider=memory`. The memory provider keeps topics in memory
only; they are gone when the server stops. The log goes to the console and to `data-collector-server/application.log`,
and the integrity check index to `data-collector-server/lmdb`. The steps in sections 3 and 4 work the same way against
this server, except that no files are written under `examples/target`.

## 2. Start the server

The `examples/` directory holds configuration profiles and Compose files. The `filesystem` profile writes topics as Avro
files to `examples/target/avro/rawdata-store`, through the rawdata-client `filesystem` provider. Its configuration is
`examples/profile/filesystem/conf/application.properties`:

```properties
content.stream.connector=rawdata
data.collector.certs.directory=/certs

data.collector.worker.threads=20
data.collector.http.client.timeout.seconds=3600
data.collector.http.request.timeout.seconds=3600

rawdata.client.provider=filesystem
filesystem.storage-folder=/target/avro/rawdata-store
local-temp-folder=/target/avro/temp
```

Start it with the dev image:

```sh
cd examples
make start-filesystem-dev
make tail-filesystem-dev    # follow the log; Ctrl-C to stop following
```

Every endpoint requires a bearer token. The token is a secret, never a value of the configuration: `make` makes one
the first time as the file `examples/.dc-secrets/bearer-token`, which git ignores, and the Compose files mount that
directory on `/dc-secrets`, where the server reads it with the secrets provider `mounted`
(`http.authentication.bearer.secret=bearer-token`, see [the server's token](administration.md#the-servers-token)).
The file is readable by every user of the machine, as the container's user must read it, so on a shared machine
write a token of your own elsewhere and mount that. The `curl` commands below send it from `DC_TOKEN`:

```sh
export DC_TOKEN="$(cat .dc-secrets/bearer-token)"
```

`make start-filesystem-dev` runs `docker compose -f docker-compose-filesystem.yml up -d` with `DC_IMAGE=data-collector:dev`
and `PROFILE=filesystem`. The Compose file publishes ports 9990 (HTTP) and 9992 (JMX) on 127.0.0.1 only, and mounts
`.dc-secrets` on `/dc-secrets`, `profile/filesystem/conf` on `/conf`, `certs` on `/certs` and `target` on `/target`.

The same with plain `docker run`:

```sh
cd examples
docker run --rm -p 127.0.0.1:9990:9990 \
  -e DC_http.authentication.secrets.provider=mounted \
  -e DC_http.authentication.secrets.mounted.directory=/dc-secrets \
  -e DC_http.authentication.bearer.secret=bearer-token \
  -v "$PWD/.dc-secrets:/dc-secrets:ro" \
  -v "$PWD/profile/filesystem/conf:/conf" \
  -v "$PWD/target:/target" \
  data-collector:dev
```

The container runs as user 10001. On Linux, `examples/target` must be writable for that user (or for group 0), or the
filesystem provider cannot create its folders. On Docker Desktop, bind mounts are writable from the container.

Check that the server answers:

```sh
curl -H "Authorization: Bearer $DC_TOKEN" -i localhost:9990/ping            # 200, empty body
curl -H "Authorization: Bearer $DC_TOKEN" -i localhost:9990/health/ready    # 200 when the server is running, 503 otherwise
```

## 3. Run a specification

`examples/specs/enhetsregisteret-test-spec.dc` pages through the public Enhetsregisteret API
(`https://data.brreg.no/enhetsregisteret/api/enheter`). It publishes each organisation as a position on the topic
`enhetsregister`, with the organisation number as the position. The task's setting `limit=499` ends the run early,
so the task finishes on its own. It is written in the [specification language](language/README.md).

Submit it with `PUT /tasks`. The body is the text of the specification, as UTF-8; `--data-binary` sends the file as
it is, with its line ends:

```sh
cd examples
curl -H "Authorization: Bearer $DC_TOKEN" -X PUT -i 'localhost:9990/tasks?limit=499&read-ahead=30' -H 'content-type: text/plain; charset=utf-8' --data-binary @specs/enhetsregisteret-test-spec.dc
```

The server answers `201 Created` with no body; the response does not carry the task id. A second `PUT` of the same specification while it runs is answered with `409 Conflict`:
a topic has one writer, and the server runs one task on a topic (here `enhetsregister`). A specification whose topic
reads a parameter runs for each value at once: `ske-sirius-person-spec.dc` collects to `sirius-person-utkast` by
default and to `sirius-person-fastsatt` with `PUT /tasks?event=fastsatt`. `make collect-enheter-test` sends the
same request.

List the running tasks:

```sh
curl -H "Authorization: Bearer $DC_TOKEN" localhost:9990/tasks
```

```json
[ {
  "task-id" : "019aa1d2-7c3e-7b41-a1f0-5c2d9e8b3f60",
  "specification-id" : "Enhetsregisteret",
  "description" : "Collect enhetsregiseret"
} ]
```

Follow the task in the health report. While it runs, it has an entry `worker-<task-id>` with its request count, the
topic and the last published position:

```sh
curl -H "Authorization: Bearer $DC_TOKEN" localhost:9990/health
```

When the task ends, it leaves `GET /tasks` and its last report moves to the `worker-history` list in `/health`. To
stop it early, cancel it with its task id:

```sh
curl -H "Authorization: Bearer $DC_TOKEN" -X DELETE -i localhost:9990/tasks/019aa1d2-7c3e-7b41-a1f0-5c2d9e8b3f60
```

The content is under `examples/target/avro/rawdata-store`, in the layout of the rawdata-client filesystem provider.

## 4. Check the topic

The integrity check reads a topic from its first to its last position, indexes every message in an LMDB database, and
reports positions that were published more than once. Start it for the topic `enhetsregister`:

```sh
curl -H "Authorization: Bearer $DC_TOKEN" -X PUT -i localhost:9990/check-integrity/enhetsregister    # 201 Created
```

List the checks and read the summary of this one:

```sh
curl -H "Authorization: Bearer $DC_TOKEN" localhost:9990/check-integrity
curl -H "Authorization: Bearer $DC_TOKEN" localhost:9990/check-integrity/enhetsregister
```

```json
{
  "topic" : "enhetsregister",
  "status" : "CLOSED",
  "started" : "2026-11-20T09:20:11.204Z",
  "ended" : "2026-11-20T09:20:11.236Z",
  "since" : "0 days, 0 hours, 0 minutes, 9 seconds, 112 millis",
  "firstPosition" : "916627939",
  "lastPosition" : "933741958",
  "currentPosition" : "933741958",
  "checkedPositions" : 476,
  "averageCheckedPositionsPerSecond" : 52.89,
  "duplicatePositions" : 0,
  "affectedPositions" : 0
}
```

The positions are what the source gives, so yours differ. `status` is `RUNNING` while the check reads the topic and
`CLOSED` when it is done. `GET
/check-integrity/enhetsregister/full` returns the summary with the list of duplicate positions and their message ids.
See [REST API: integrity check](rest-api.md#integrity-check) and
[Administration: integrity check and recovery](administration.md#integrity-check-and-recovery).

## 5. Stop the server

```sh
cd examples
make stop-filesystem-dev
```

This runs `docker compose ... down -v`. The topics stay in `examples/target`. The integrity check index lives in the
container (`/var/lib/dc/lmdb`, the image's default location) and is removed with it.

## Next steps

- Write your own specification: [Specification language](language/README.md).
- Run specifications from your own Java application with a `Worker`, without the server:
  [Developer guide](developer-guide.md).
- Every endpoint of the server: [REST API](rest-api.md).
- Configuration keys, the Docker image, logging, metrics, PostgreSQL, encryption and client certificates:
  [Administration](administration.md).
- How the engine, the content streams and the server fit together: [Architecture](architecture.md).
- The other Compose setups (PostgreSQL, Google Cloud Storage, Amazon S3, encryption with mounted secrets) and specifications:
  [Examples](../examples/README.md).
