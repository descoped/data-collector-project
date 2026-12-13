---
title: "Releasing"
description: "How a release of dc is made: the server image on Docker Hub and the GitHub release, from CI, and the SNAPSHOTs of the libraries between releases."
order: 3
---

# Releasing

Releases are made only by the owner, or on the owner's explicit word. A release of dc is two things, both from
`master`, both made by the workflow `Release` (`.github/workflows/release.yml`):

1. **Docker Hub**: the server's three images, `descoped/data-collector` (regular, distroless and debug), for
   `linux/amd64` and `linux/arm64`, with an SBOM and the provenance of the build, signed with cosign. How to run and
   check them is in [Running dc](user/operations.md#the-image).
2. **The GitHub release** of the tag `v<version>`, for example `v4.0.0`, with the version's section of `CHANGELOG.md`
   as its notes.

No jar is released. The server and the plug-ins it ships (every plug-in of `plugins/`) reach users inside the image. The
libraries (the SDK's modules, the other plug-ins, the test harness) are published only as SNAPSHOTs, below; how
released versions of them will be distributed is not decided yet.

The tag is the version with a `v`. No version was released before 4.0.0. The tags of the imported repositories keep
their names (`data-collector-api/2.0.4`), as do `base-3.0.0`, `base-4.0.0` and `engine-nodes-last`.

## SNAPSHOTs

SNAPSHOTs go only to Descoped's AWS CodeArtifact repository, read publicly at <https://maven.descoped.io/>, for
development across repositories. CI's job `snapshot` publishes them after a green build:

- a push to `master` publishes the current `X.Y.Z-SNAPSHOT`, and so does a run by hand on `master`
  (`gh workflow run ci.yml --ref master`, needed after a release, whose commits start no CI);
- a run by hand on another branch publishes `X.Y.Z-<branch>-SNAPSHOT`, which never replaces master's;
- a pull request or a tag publishes nothing, and a release version is skipped without taking any credentials.

Every module but the integration tests, the collectors and the simulators is published as a SNAPSHOT, with its sources jar.
The POM has no `<distributionManagement>`, so `deploy` without a target fails, and a release version can never go to
maven.descoped.io. The job names the target on its command line (`-DaltSnapshotDeploymentRepository`, which applies
to SNAPSHOTs only). The publishing endpoint is in no file of this repository: CI assumes the role from the
organisation secret `CODEARTIFACT_SNAPSHOTS_ROLE_ARN`, looks up the endpoint, and writes a `settings.xml` with the
token bound to the endpoint's origin. The account, the token and the endpoint are masked in the log. The details are
in [The build](developer/build.md#snapshots).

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
- The organisation secrets `DOCKERHUB_USERNAME` and `DOCKERHUB_TOKEN` (a token that may push to
  `descoped/data-collector`) reach this repository. The environment `release` allows `master` only and asks for no
  approval: the go-ahead is the owner's, given before the run starts.
- A dry run checks it all without pushing or publishing anything:
  `gh workflow run release.yml --ref master -f version=X.Y.Z -f dry_run=true`. It runs the checks on master's last
  commit, with the version set, and builds the three images for both platforms. It needs CI to have passed on that
  commit, and it takes the section `## [X.Y.Z] - Unreleased` as well as a dated one.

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

The outside builds, `examples/plugin-template` and `examples/embedding`, are no modules of the reactor, so the release
plugin does not change their `dc.version` by itself. Its builds activate the root POM's profile `outside-builds` (the
plugin's `arguments`, `-Doutside-builds`): before the build of the release, and in the step back to the next
SNAPSHOT (`completionGoals`, `validate`), it sets their `dc.version` to the reactor's version and stages them with
`git add`, and each of the plugin's two commits takes them with its POMs: the plugin's git provider, `gitexe`, which
the root POM names (`providerImplementations`, as `git`; not `jgit`), commits the whole index. `SdkBoundaryTest` holds them to the reactor's version. A
`-Darguments=...` on the command line replaces the plugin's `arguments`, so it must keep `-Doutside-builds`, or the
build of the release fails in `SdkBoundaryTest`. A `release:prepare -DdryRun=true` runs the step too and leaves both
POMs changed and staged: restore them as below.

### 2. Docker Hub and the GitHub release

```sh
gh workflow run release.yml -f version="${version:?}"
gh run watch
```

Before anything is pushed, the job `check` checks that the tag is in master's history and changes only the POMs of
its parent, that CI passed on that parent, that the POMs of the tag have the version, that `CHANGELOG.md` has the
dated section and that it fits GitHub's release notes, and that no dependency is a SNAPSHOT. Then:

- The job `images` builds the three images from the tag, pushes them with their tags, an SBOM and the provenance, and
  signs each by its digest with cosign (keyless, by the workflow's identity on GitHub):

  | Tags | Image |
  |---|---|
  | `X.Y.Z`, `X.Y`, `X`, `latest` | regular |
  | `X.Y.Z-distroless`, `X.Y-distroless`, `X-distroless`, `distroless` | distroless |
  | `X.Y.Z-debug`, `X.Y-debug`, `X-debug`, `debug` | debug |

  The tags `X.Y`, `X` and `latest` move to every release, so a release of an older line moves them backwards.
- The job `github-release` checks that the three images are on Docker Hub, then publishes the GitHub release
  `v$version`, titled `Data Collector $version`, with the section `## [$version] - <date>` of `CHANGELOG.md` as its
  notes, as the latest release.

The build is reproducible (`project.build.outputTimestamp`): the jars in the images are the bytes a rebuild of the
tag on JDK 27 gives, and the images are built with the time of the commit in every file and layer
(`SOURCE_DATE_EPOCH`).

Then publish the next SNAPSHOT, since neither the release's commits nor a pull request that changes only Markdown
start CI on `master`:

```sh
gh workflow run ci.yml --ref master
```

## If something goes wrong

- **`release:prepare` fails before it pushes**: first unstage and restore the outside builds, which its build may
  have staged at the release version (`git restore --staged --worktree examples/plugin-template/pom.xml
  examples/embedding/pom.xml`), so that the rollback's commit does not take them; then run `./mvnw release:rollback`,
  fix the cause, and prepare again.
- **A check of the workflow fails**: nothing was pushed or published. Fix the cause on `master`. If the tag must move,
  delete it (`git push origin :refs/tags/v<version>`) and revert the release's two commits, then prepare again.
- **The job `images` fails**: run the failed jobs again, `gh run rerun <run> --failed`. The job is safe to run again:
  it builds the same commit from the same base images, and moves the tags to the images it pushes and signs.
- **A tag was pushed but nothing is published**: fix forward, or delete the tag and revert the release commits, but
  only while no image of the version is on Docker Hub.
- **The GitHub release fails**: fix the cause and run the failed job again; it updates a release it created already.
  It reads the CHANGELOG from the tag, so if the tag has no section for the version, create the release by hand:
  `gh release create v<version> --verify-tag` with the notes.
