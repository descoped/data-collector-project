---
title: "Releasing"
description: "How a release of dc is made: the SDK's jars on Maven Central, the server image on Docker Hub and the GitHub release, all from CI, and the SNAPSHOTs between releases."
order: 3
---

# Releasing

Releases are made only by the owner, or on the owner's explicit word. A release of dc is three things, all from
`master`, all made by the workflow `Release` (`.github/workflows/release.yml`):

1. **Maven Central**: the SDK's jars, under the group `io.descoped.dc`, with sources, Javadoc and GPG signatures:
   `data-collector-bom`, `data-collector-api`, `data-collector-dsl`, `data-collector-dsl-model`, `data-collector-core`,
   `data-collector-testkit` and `data-collector-testutils`, and what their POMs need: the parent POM
   `data-collector-project`, `data-collector-server-base` (testutils depends on it) and
   `data-collector-connector-content-stream-rawdata` (the test kit's content store). The workflow signs them with the
   release signing subkey, uploads them, and the Central Portal publishes them. What each artifact is for is in
   [The SDK](developer/sdk.md#the-artifacts).
2. **Docker Hub**: the server's three images, `descoped/data-collector` (regular, distroless and debug), for
   `linux/amd64` and `linux/arm64`, with an SBOM and the provenance of the build, signed with cosign. How to run and
   check them is in [Running dc](user/operations.md#the-image).
3. **The GitHub release** of the tag `v<version>`, for example `v4.0.0`, with the version's section of `CHANGELOG.md`
   as its notes.

No other module is on Central. The server and the plug-ins it ships (`css` and `browser`) reach users inside the
image. The content store `discarding`, the store of host state `postgres`, the simulators and the samples are built
from the tag.

The tag is the version with a `v`. No version was released before 4.0.0. The tags of the imported repositories keep
their names (`data-collector-api/2.0.4`), as do `base-3.0.0`, `base-4.0.0` and `engine-nodes-last`.

## SNAPSHOTs

A SNAPSHOT never goes to Central: the Portal limits monthly publishing, and the profile `central` refuses a SNAPSHOT
version or a SNAPSHOT dependency. SNAPSHOTs go only to Descoped's AWS CodeArtifact repository, read publicly at
<https://maven.descoped.io/>, for development across repositories. CI's job `snapshot` publishes them after a green
build:

- a push to `master` publishes the current `X.Y.Z-SNAPSHOT`, and so does a run by hand on `master`
  (`gh workflow run ci.yml --ref master`, needed after a release, whose commits start no CI);
- a run by hand on another branch publishes `X.Y.Z-<branch>-SNAPSHOT`, which never replaces master's;
- a pull request or a tag publishes nothing, and a release version is skipped without taking any credentials.

Every module but the samples and the simulators is published as a SNAPSHOT, with its sources jar. The POM has no
`<distributionManagement>`, so `deploy` without a target fails, and a release version can never go to
maven.descoped.io. The job names the target on its command line (`-DaltSnapshotDeploymentRepository`, which applies to
SNAPSHOTs only). The publishing endpoint is in no file of this repository: CI assumes the role from the organisation
secret `CODEARTIFACT_SNAPSHOTS_ROLE_ARN`, looks up the endpoint, and writes a `settings.xml` with the token bound to
the endpoint's origin. The account, the token and the endpoint are masked in the log. The details are in
[The build](developer/build.md#snapshots).

## What a release costs on Central

The namespace `io.descoped` has a small monthly budget of releases and files, shared by every Descoped project, and a
version on Central can never be changed or removed. A release of dc costs **10 releases** (one for each module in the
bundle) and **136 files**. Each of the 8 jar modules has its jar, POM, sources and Javadoc, each with a signature, an
MD5 and a SHA-1 (16 files). Each of the 2 pom modules has its POM with the same three (4 files). Without the
signatures the bundle has 102 files.

Only these modules go. Every other module sets `skipPublishing` (central-publishing-maven-plugin ignores
`maven.deploy.skip`), and `.github/scripts/check-central-bundle.sh` refuses a bundle that holds one module, file or
version more or less, before anything is uploaded. A module added to the SDK is the owner's decision, and is added to
that script, to the BOM and to this page in the same pull request.

## Before a release

- `master` is green: CI (`Build (JDK 27)`) passed on the commit the release is prepared from, and so did the live
  tests (`gh workflow run live.yml`). A pull request that changes only Markdown, the site or `.claude/` starts no CI on
  `master`. Run it by hand then (`gh workflow run ci.yml --ref master`), since the release checks it.
- No dependency is a SNAPSHOT: the Descoped libraries dc needs (secrets-client, encryption-util, safe-buffers) are
  released, and the root POM names their releases.
- `CHANGELOG.md` has the version's section with its date, `## [X.Y.Z] - YYYY-MM-DD`, which becomes the GitHub
  release's notes. Write it for the people who use dc: what the release brings, the highlights and why they matter,
  what to do when upgrading, and the main fixes in a line each. GitHub takes at most 125,000 characters, and the
  workflow checks it. A pull request dates the section before `release:prepare`, so the tag holds it.
- The organisation secrets the workflow uses reach this repository: `GPG_SIGNING_KEY` and `GPG_PASSPHRASE` (a
  signing subkey of the owner's key, whose public key, with the subkey and the owner's user ID and its verified email,
  is on `keys.openpgp.org`), `CENTRAL_TOKEN_USER` and `CENTRAL_TOKEN_PASSWORD` (the Central Portal token), and
  `DOCKERHUB_USERNAME` and `DOCKERHUB_TOKEN` (a token that may push to `descoped/data-collector`). The environment
  `release` allows `master` only and asks for no approval: the go-ahead is the owner's, given before the run starts.
- A dry run checks it all without uploading or pushing anything:
  `gh workflow run release.yml --ref master -f version=X.Y.Z -f dry_run=true`. It sets the version on master's last
  commit, builds and signs the bundle, checks it and a signature against the public key on `keys.openpgp.org`, and
  builds the three images for both platforms. It needs CI to have passed on that commit, and it takes the section
  `## [X.Y.Z] - Unreleased` as well as a dated one. While a dependency is still a SNAPSHOT it warns of it and goes on;
  a release stops there.
- The Portal's Usage Center (Publishing Settings) has room this month for 10 releases and 136 files. Read the
  namespace's row under "Usage by Namespace": it has the namespace's raised limits, while the overview cards above it
  show the organisation's standard ones.

## The steps

Set the versions first, for this release. The commands stop on an unset variable instead of passing an empty one:

```sh
version=4.0.0              # the release
next=4.0.1-SNAPSHOT        # the development version after it
```

### 1. Prepare: the version and the tag

On a clean checkout of `master`, as it is on GitHub, with `JAVA_HOME` at a JDK 27. CI must have passed on its last
commit. If that commit changed only Markdown (as the pull request that dates the CHANGELOG section does), CI did not
run on it: run `gh workflow run ci.yml --ref master` and wait until it passes.

```sh
./mvnw -B release:prepare -DreleaseVersion="${version:?}" -DdevelopmentVersion="${next:?}"
./mvnw release:clean
```

`release:prepare` builds and tests on JDK 27, commits the release version (and `project.build.outputTimestamp`, the
time of the release), tags it `v$version`, commits the next SNAPSHOT, and pushes both commits and the tag to `master`
(a protected `master` needs a bypass for the owner). It refuses a SNAPSHOT dependency. This is the release's only test
run: its commits carry the release plugin's `[skip ci]` prefix, and CI does not run on tags. `release:perform` is never
used. `release:clean` removes the files `release:prepare` leaves (`release.properties`, `pom.xml.releaseBackup`).

### 2. Maven Central, then Docker Hub

```sh
gh workflow run release.yml -f version="${version:?}"
gh run watch
```

Before anything is signed or published, the workflow checks that the tag is in master's history and changes only the
POMs of its parent, that CI passed on that parent, that the POMs of the tag have the version, that `CHANGELOG.md` has
the dated section and that it fits GitHub's release notes, and that no dependency is a SNAPSHOT. Then:

- The job `central` builds the tag once on JDK 27 with the profiles `central` and `sign`, without tests and without
  an upload. Every artifact is signed with the release signing subkey, and the bundle is checked (the modules above,
  136 files). That very file is then uploaded with the Central Portal's publisher API (`publishingType=AUTOMATIC`), so
  what was checked is what Central gets, and Maven never sees the Portal token. The job waits until the Portal has
  validated the bundle, usually a few minutes and at most 30, so a rejected bundle fails the run and the Portal's
  errors are printed. The Portal then publishes it by itself, in 10 to 60 minutes, with no runner waiting. Publishing
  is final. A version already on Central is not uploaded again.
- The job `images` runs once the bundle is validated. It builds the three images from the tag, pushes them with their
  tags, an SBOM and the provenance, and signs each by its digest with cosign (keyless, by the workflow's identity on
  GitHub):

  | Tags | Image |
  |---|---|
  | `X.Y.Z`, `X.Y`, `X`, `latest` | regular |
  | `X.Y.Z-distroless`, `X.Y-distroless`, `X-distroless`, `distroless` | distroless |
  | `X.Y.Z-debug`, `X.Y-debug`, `X-debug`, `debug` | debug |

  The tags `X.Y`, `X` and `latest` move to every release, so a release of an older line moves them backwards.

### 3. The GitHub release

Once the version is on Maven Central:

```sh
curl -sfI "https://repo1.maven.org/maven2/io/descoped/dc/data-collector-api/${version:?}/data-collector-api-${version:?}.pom"
gh workflow run release.yml -f version="${version:?}" -f step=github-release
```

The step `github-release` checks that the version is on `repo1.maven.org` and that its three images are on Docker Hub,
and fails at once if not (run it again later). Then it publishes the GitHub release `v$version`, titled
`Data Collector $version`, with the section `## [$version] - <date>` of `CHANGELOG.md` as its notes, as the latest
release.

The build is reproducible (`project.build.outputTimestamp`): the jars are the bytes a rebuild of the tag on JDK 27
gives, and the images are built with the time of the commit in every file and layer (`SOURCE_DATE_EPOCH`).

Then publish the next SNAPSHOT, since neither the release's commits nor a pull request that changes only Markdown
start CI on `master`:

```sh
gh workflow run ci.yml --ref master
```

## If something goes wrong

- **`release:prepare` fails before it pushes**: run `./mvnw release:rollback`, fix the cause, and prepare again.
- **A check of the workflow fails**: nothing was signed or published. Fix the cause on `master`. If the tag must move,
  delete it (`git push origin :refs/tags/v<version>`) and revert the release's two commits, then prepare again.
- **The upload fails, or the Portal rejects the deployment**: never just run it again, since every upload may count
  against the monthly file count. First look in the Portal under Deployments: is there a deployment for the version,
  and in what state? Find the cause and fix it, drop a failed deployment, then run the workflow again. A `401` means
  the Portal token in `CENTRAL_TOKEN_USER` and `CENTRAL_TOKEN_PASSWORD` was not sent or is no longer valid. A
  signature Central rejects means `keys.openpgp.org` does not serve the subkey (or the owner's user ID).
- **The job `images` fails after Central validated the bundle**: run only that job again,
  `gh run rerun <run> --failed`. A new run of the step `central` would upload the bundle again while the version is
  not yet on repo1. The job is safe to run again: it builds the same commit from the same base images, and moves the
  tags to the images it pushes and signs.
- **The version is not on Central an hour after the step `central`**: never run that step again before looking in
  the Portal under Deployments. A deployment still publishing finishes by itself, and a second upload would count
  against the monthly file count. Once the version is on Central, the step `central` skips the upload and builds the
  images.
- **A tag was pushed but nothing is published**: fix forward, or delete the tag and revert the release commits, but
  only while nothing for the version is on Central.
- **The GitHub release fails**: fix the cause and run the step `github-release` again; it updates a release it
  created already. It reads the CHANGELOG from the tag, so if the tag has no section for the version, create the
  release by hand: `gh release create v<version> --verify-tag` with the notes.
