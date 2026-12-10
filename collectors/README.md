# Collectors

A collector is the work of collecting from one domain: its specifications in `specs/`, its tests, and a simulator of
its source with made-up data, so that its golden runs run on every build without the source. The collectors are
not part of dc. They build on its specification language and its engine as any user's specifications do, and they
are never published.

Each collector is a Maven module of its own. Its golden runs replay its specifications against its simulator and
compare what they publish with the files in `src/test/resources/golden`, as dc's own golden runs do. Its tests against
the real source need access to it, and are disabled.

| Collector | Source | Status |
|---|---|---|
| [`moveit`](moveit/README.md) | MOVEit Transfer, a product with a public REST API | active |
| [`confluence`](confluence/README.md) | Confluence Cloud, a product with a public REST API | active |
| [`freg`](freg/README.md) | Skatteetaten, Folkeregisteret (FREG) | deprecated |
| [`sirius`](sirius/README.md) | Skatteetaten, Sirius tax return sharing | deprecated |
| [`toll-tvinn`](toll-tvinn/README.md) | Tolletaten, Tvinn clearance feed | deprecated |
| [`altinn3`](altinn3/README.md) | Altinn 3 storage | deprecated |

The specifications for Brønnøysundregistrene's Enhetsregisteret, a public source, are dc's own examples, in
[`examples/specs`](../examples/specs).

## Active and deprecated

An active collector is kept working: when dc changes, its specifications and tests change with it.

A deprecated collector is prior art, kept for reference. It came with the code dc was built from, and it has not been
run against its source since, for want of access. It still compiles and its golden runs still run against its
simulator on every build, so a change to dc that breaks it shows. Its simulator follows the source's public
documentation where there is one, and the shape of its specifications where there is none, so it shows what the
specification expects, not what the source does today.

## Running one against its source

A specification is the body of `PUT /tasks`, as [Getting started](../docs/user/getting-started.md) shows. Each
collector's README says what its source needs: the agreement with its owner, the client certificate or the login, and
the settings.
