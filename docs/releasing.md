---
title: "Releasing"
description: >-
  How a release of dc is made, in one procedure from CI: the Java artifacts on maven.descoped.io/releases/, the server
  image on Docker Hub and the GitHub release, how each is checked afterwards, and the SNAPSHOTs between releases.
order: 3
---

# Releasing

Releases are made only by the owner, or on the owner's explicit word. A release of dc is one procedure:
`release:prepare` on a checkout of `master`, then one run of the workflow `Release` (`.github/workflows/release.yml`),
which publishes three things, in this order:

1. **The Java artifacts** on Descoped's AWS CodeArtifact repository `maven-releases`, read publicly at
   <https://maven.descoped.io/releases/>: every module but the integration tests, the coverage, the collectors and the
   simulators (they set `maven.deploy.skip`), each jar with its sources jar. They never go to Maven Central. A
   version there is permanent: CodeArtifact refuses a changed file, and no one deletes a release.
2. **Docker Hub**: the server's three images, `descoped/data-collector` (regular, distroless and debug), for
   `linux/amd64` and `linux/arm64`, with an SBOM and the provenance of the build, signed with cosign. How to run and
   check them is in [Running dc](user/operations.md#the-image).
3. **The GitHub release** of the tag `v<version>`, `vX.Y.Z`, with the version's section of `CHANGELOG.md` as its
   notes.

How a project depends on the released artifacts is in [The SDK](developer/sdk.md#depending-on-the-sdk).

The tag is the version with a `v` (`tagNameFormat` of the release plugin). The workflow releases only such a tag; the
other tags of the repository, those of the repositories imported into it and a few named marks, are no releases.

## SNAPSHOTs

Between releases, CI's job `snapshot` publishes the libraries as SNAPSHOTs to <https://maven.descoped.io/> after a
green build on `master`. The commits of a release start no CI, so after a release run
`gh workflow run ci.yml --ref master` to publish the next SNAPSHOT. How the job works is in
[The build](developer/build.md#snapshots).

## Before a release

- `master` is green: CI (`Build (JDK 27)`) passed on the commit the release is prepared from, and so did the live
  tests (`gh workflow run live.yml`). A pull request that changes only Markdown, the site, `.claude/` or a workflow
  other than `ci.yml` starts no CI on `master`. Run it by hand then (`gh workflow run ci.yml --ref master`), since the
  release checks it.
- No dependency is a SNAPSHOT: the Descoped libraries dc needs (service-provider-api, dynamic-configuration,
  secrets-client, encryption-util, safe-buffers, rawdata-client) are released, and the root POM names their releases.

  Not finished: the root POM names rawdata-client at a SNAPSHOT (`rawdata-client.version`), so a release first needs
  a release of rawdata-client.
- `CHANGELOG.md` has the version's section with its date, `## [X.Y.Z] - YYYY-MM-DD`, which becomes the GitHub
  release's notes. Write it for the people who use dc: what the release brings, the highlights and why they matter,
  what to do when upgrading, and the main fixes in a line each. GitHub takes at most 125,000 characters, and the
  workflow checks it. A pull request dates the section before `release:prepare`, so the tag holds it.
- The organisation secrets reach this repository: `CODEARTIFACT_RELEASES_ROLE_ARN` (the role that may publish to
  `maven-releases`, from `master` only), `DOCKERHUB_USERNAME` and `DOCKERHUB_TOKEN` (a token that may push to
  `descoped/data-collector`). The job `images` runs in the environment `release`, which allows `master` only and asks
  for no approval: the go-ahead is the owner's, given before the run starts. The job `maven-releases` runs in no
  environment, since the role admits a job of `master` only and AWS knows a job in an environment by its environment,
  not its branch.
- A dry run checks it all without deploying, pushing or publishing anything (see
  [Testing the procedure before the first release](#testing-the-procedure-before-the-first-release)).

## The steps

Set the versions first, for this release. The commands stop on an unset or empty variable instead of passing an
empty one:

```sh
version=        # the release, X.Y.Z
next=           # the development version after it, X.Y.Z-SNAPSHOT
```

### 1. Prepare: the version and the tag

On a clean checkout of `master`, as it is on GitHub, with `JAVA_HOME` at a JDK 27. CI must have passed on its last
commit. If that commit changed only Markdown (as the pull request that dates the CHANGELOG section does), CI did not
run on it: run `gh workflow run ci.yml --ref master` and wait until it passes.

```sh
./mvnw -B release:prepare -DreleaseVersion="${version:?}" -DdevelopmentVersion="${next:?}"
./mvnw release:clean
```

`release:prepare` builds and tests on JDK 27 (`clean verify`, the fast tier, with the profile `outside-builds`),
commits the release version (and `project.build.outputTimestamp`, the time of the release), tags it `v$version`,
commits the next SNAPSHOT, and pushes both commits and the tag to `master` (a protected `master` needs a bypass for the
owner). It refuses a SNAPSHOT dependency. This is the release's only test run: its commits carry the release plugin's
`[skip ci]` prefix, and CI does not run on tags. `release:perform` is never used. `release:clean` removes the files
`release:prepare` leaves (`release.properties`, `pom.xml.releaseBackup`).

The outside builds, `examples/plugin-template` and `examples/embedding`, are no modules of the reactor, so the release
plugin does not change their `dc.version` by itself. Its builds activate the root POM's profile `outside-builds` (the
plugin's `arguments`, `-Doutside-builds`): before the build of the release, and in the step back to the next SNAPSHOT
(`completionGoals`, `validate`), it sets their `dc.version` to the reactor's version and stages them with `git add`, and
each of the plugin's two commits takes them with its POMs: the plugin's git provider, `gitexe`, which the root POM names
(`providerImplementations`, as `git`; not `jgit`), commits the whole index. `SdkBoundaryTest` holds them to the
reactor's version. A `-Darguments=...` on the command line replaces the plugin's `arguments`, so it must keep
`-Doutside-builds`, or the build of the release fails in `SdkBoundaryTest`. A `release:prepare -DdryRun=true` runs the
step too and leaves both POMs changed and staged: restore them as below.

### 2. Publish: one run of the workflow

```sh
gh workflow run release.yml --ref master -f version="${version:?}"
gh run watch
```

The run has four jobs. Each starts only when the one before it passed, so nothing is published when a check fails, and
no image is pushed before the Java artifacts are on `maven-releases`.

1. **`check`** checks that the version is three numbers and the run is on `master`, that the tag is in master's
   history and changes only the POMs of its parent, that CI passed on that parent, that the POMs of the tag have the
   version, that `CHANGELOG.md` has the dated section and that it fits GitHub's release notes, and that no dependency
   is a SNAPSHOT. It publishes nothing.
2. **`maven-releases`** builds the tag on JDK 27 without tests, deploys it first to a folder of the runner (which
   names every module a release publishes, in the run's summary), and then to `maven-releases` with sources jars. It
   takes the role of `CODEARTIFACT_RELEASES_ROLE_ARN` by GitHub's OIDC token for at most 15 minutes, looks up the
   endpoint, and binds the CodeArtifact token to that endpoint alone; the account and the endpoint are masked in the
   log. A module reads back only once its `maven-metadata.xml` is uploaded, after its files, so a version is taken as
   deployed when every module the folder names reads back; such a version is not deployed again.
3. **`images`** builds the three images from the tag, pushes them with their tags, an SBOM and the provenance, and
   signs each by its digest with cosign (keyless, by the workflow's identity on GitHub).
4. **`github-release`** checks that every module `maven-releases` deployed reads back from
   <https://maven.descoped.io/releases/> and that the three images are on Docker Hub, then publishes the GitHub
   release `v$version`, titled `Data Collector $version`, with the section `## [$version] - <date>` of `CHANGELOG.md`
   as its notes, as the latest release.

The tags of the images:

| Image | Tags |
|---|---|
| regular | `X.Y.Z`, `X.Y`, `X`, `latest` |
| distroless | `X.Y.Z-distroless`, `X.Y-distroless`, `X-distroless`, `distroless` |
| debug | `X.Y.Z-debug`, `X.Y-debug`, `X-debug`, `debug` |

The tags `X.Y`, `X` and `latest` move to every release, so a release of an older line moves them backwards.

The build is reproducible (`project.build.outputTimestamp`): the jars on `maven-releases` and in the images are the
bytes a rebuild of the tag on JDK 27 gives, and the images are built with the time of the commit in every file and
layer (`SOURCE_DATE_EPOCH`).

### 3. Check what was published

Each part is checked from outside, as a user meets it.

- **The Java artifacts.** The POM of the API reads back, and a build resolves the server with every plug-in it ships,
  and the test kit, from the releases alone, into a local repository that is thrown away:

  ```sh
  curl --fail --head "https://maven.descoped.io/releases/io/descoped/dc/data-collector-api/${version:?}/data-collector-api-${version:?}.pom"
  repo="$(mktemp -d)"
  for coordinates in data-collector-server:"$version" data-collector-testkit:"$version" data-collector-bom:"$version":pom; do
    ./mvnw -B -q -N dependency:get -Dartifact="io.descoped.dc:$coordinates" -Dmaven.repo.local="$repo" \
      -DremoteRepositories=descoped-releases-public::default::https://maven.descoped.io/releases/
  done
  rm -rf "$repo"
  ```

- **The images.** Each variant is on Docker Hub for both platforms, and its signature is the workflow's
  ([Running dc](user/operations.md#the-image) has the `cosign verify` line):

  ```sh
  for tag in "${version:?}" "${version:?}-distroless" "${version:?}-debug"; do
    docker buildx imagetools inspect "descoped/data-collector:$tag"
  done
  ```

- **The GitHub release.** `gh release view "v${version:?}"` shows the notes of the CHANGELOG section.

Then publish the next SNAPSHOT, since neither the release's commits nor a pull request that changes only Markdown
start CI on `master`:

```sh
gh workflow run ci.yml --ref master
```

## If something goes wrong

What can be done again depends on what was published: a version on `maven-releases` is permanent, while the tags of
the images move to whatever is pushed last.

- **`release:prepare` fails before it pushes**: first unstage and restore the outside builds, which its build may
  have staged at the release version (`git restore --staged --worktree examples/plugin-template/pom.xml
  examples/embedding/pom.xml`), so that the rollback's commit does not take them; then run `./mvnw release:rollback`,
  fix the cause, and prepare again.
- **The job `check` fails**: nothing was published. Fix the cause on `master`. If the tag must move, delete it
  (`git push origin :refs/tags/v<version>`) and revert the release's two commits, then prepare again.
- **The job `maven-releases` fails**: run the failed jobs again, `gh run rerun <run> --failed`. Before the deploy
  step nothing was published. If the deploy stopped halfway, some modules do not read back, so the run again deploys:
  the build is reproducible, and CodeArtifact accepts the same bytes a second time, so what was deployed is accepted
  and the rest is added. If CodeArtifact answers `409` for a file, the rebuild differs (another
  JDK, a changed tag): that version can never be completed, and the release goes on as the next patch version. No
  image was pushed, since `images` waits for this job.
- **The job `images` fails**: the Java artifacts are published and stay. Run the failed jobs again,
  `gh run rerun <run> --failed`, which runs `images` and `github-release` and not `maven-releases`. The job is safe to
  run again: it builds the same commit from the same base images, and moves the tags to the images it pushes and
  signs.
- **The job `github-release` fails**: fix the cause and run the failed job again; it updates a release it created
  already. It reads the CHANGELOG from the tag, so if the tag has no section for the version, create the release by
  hand: `gh release create v<version> --verify-tag` with the notes.
- **A tag was pushed but nothing is published**: fix forward, or delete the tag and revert the release commits, but
  only while nothing of the version is on `maven-releases` or Docker Hub. Once the version is on `maven-releases`, its
  number is spent.

## Testing the procedure before the first release

A dry run tests the procedure without publishing anything:

```sh
gh workflow run release.yml --ref master -f version=X.Y.Z -f dry_run=true
```

It runs on master's last commit, at the given version, and takes the section `## [X.Y.Z] - Unreleased` as well as a
dated one. It needs CI to have passed on that commit. While a dependency is a SNAPSHOT (see
[Before a release](#before-a-release)), it stops in `check`, before the jars and the images are built.

What the dry run proves:

- **The checks** of the job `check`, as a release runs them: CI, the CHANGELOG section and its length, and no
  SNAPSHOT dependency once the reactor has the version.
- **The jars at the version.** The job `maven-releases` builds the reactor at the version and deploys it to a folder
  of the runner instead of CodeArtifact. The run's summary lists every jar and POM a release would deploy, which shows
  the published modules and that the others are left out.
- **The three images** for `linux/amd64` and `linux/arm64`, built by the job `images` at the version, in the same run
  and after `maven-releases`, as in a release.

What the dry run cannot prove, and how each is covered before the first release:

- **The role.** Not tested: a dry run assumes no role. CI's job `snapshot` takes another role the same way on every
  push to `master`, so the OIDC token, the action and the account's lookup are tested, but not this role's own trust
  and rights.
- **The deploy to `maven-releases`.** Not tested against CodeArtifact. The deploy step is the one CI's job `snapshot`
  runs against `maven-snapshots` on every push to `master` (the token, the endpoint's lookup, `repositoryOrigins` and
  `credentialScope=strict`), with another repository and a release target. On a machine of your own, the same deploy
  of a release version to a folder shows what is deployed, and at a SNAPSHOT version it fails with "repository element
  was not specified", so a SNAPSHOT can never reach `maven-releases`.
- **The login and the push to Docker Hub.** Not tested: a dry run does not log in. The first release is the token's
  first push.
- **The signatures.** Not tested: cosign signs an image that is pushed, so the signatures are checked after the first
  release ([step 3](#3-check-what-was-published)).
- **The GitHub release.** Not tested. The dry run's `check` takes the notes from `CHANGELOG.md` and checks their
  length; the release itself is checked after the first release ([step 3](#3-check-what-was-published)).
- **The read-back checks of `github-release`.** Not tested: they read a version that is on `maven-releases` and
  Docker Hub, so they first run in the first release.
- **The tag.** A dry run builds master's commit with the version set, not the tag `release:prepare` makes. The
  tag is checked by the job `check` (release:prepare's commit, its POMs at the version) only in a release.
