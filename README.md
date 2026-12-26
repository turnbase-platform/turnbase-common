# turnbase-common

> Part of [TurnBase](https://github.com/turnbase-platform/turnbase), a platform for turn-based multiplayer games — these are the internal gRPC contracts between the platform and the services behind it. Start at the [umbrella README](https://github.com/turnbase-platform/turnbase#readme).

Internal shared library for TurnBase: generated gRPC stubs for the platform ↔ Game Host contract and
the platform ↔ scan worker contract, plus internal models. Published as `io.github.turnbase-platform:turnbase-grpc`.

**This is not a public contract.** The public Game Development Kit is
[`turnbase-sdk`](https://github.com/turnbase-platform/turnbase-sdk). Nothing outside
`turnbase-platform`, `turnbase-game-host` and `turnbase-scan-worker` may depend on this artifact.

## Build

```bash
./mvnw verify                      # Spotless, Error Prone + NullAway, codegen, tests, coverage
./mvnw spotless:apply              # before merging, not after CI rejects it
./mvnw install                     # to the local repository, for a consumer's -D override
buf lint                           # contract lint; buf breaking runs in CI
```

Toolchain is pinned in `.sdkmanrc` (Temurin 21). Enable the local fast-fail once per clone:

```bash
git config core.hooksPath .githooks
```

## The protos are copies, and editing them here is a defect

`gamehost.proto` and `scanworker.proto` under `src/main/proto/turnbase/` are **committed copies**. The
authoritative files are in `docs/specs/internal-grpc/` in the [parent
repository](https://github.com/turnbase-platform/turnbase), which refreshes these:

```bash
scripts/sync-proto.sh          # in the parent repo
```

They are committed rather than copied during the build so that this repository builds from a standalone
clone — which is what its own CI checks out (ADR-0012, amended by IMP-GATE-02). The parent's
`pre-push` hook runs `scripts/sync-proto.sh --check`, because drift is otherwise silent: both
repositories keep compiling while two services disagree on the wire.

## What is generated, and where

`option java_package = "io.turnbase.grpc.<contract>.v1"` — under this repository's root package
(`conventions.md` §1), with the proto's own package as the tail so a future `turnbase.gamehost.v2`
can sit beside v1 on one classpath.

The wire identity is `turnbase.<contract>.v1.*` and is independent of the Java package. A test asserts
that, because moving the Java package must never move the service name and both peers regenerate
from the same file, so nothing else would notice.

## Two things worth knowing before you change the build

- **Almost everything here is generated.** NullAway is scoped to `io.turnbase.grpc.internal` — the
  hand-written package — and the stubs are excluded. Noise on code nobody wrote is the fastest route
  to somebody muting the tool in all five repositories ([ADR-0015](https://github.com/turnbase-platform/turnbase/blob/master/docs/decisions/0015-static-analysis-error-prone-nullaway.md)).
- **The coverage gate is currently inert**, and deliberately so: it measures the hand-written
  remainder, which is empty, so JaCoCo reports success over a bundle of zero classes. It becomes
  load-bearing on its own the moment a class lands under `io.turnbase.grpc.internal`. Do not lower
  the threshold or include the generated stubs to make the number look real.

## Releasing

`buf breaking` is the gate. Both consumers pin an exact version (`conventions.md` §5), so a breaking
change does not surface until someone bumps the property in their own repository — which is the right
place for it to surface, but only if `buf breaking` said it was breaking first.

Order when the proto changes: **this repo merges and tags → CI publishes → each consumer bumps
`<turnbase-common.version>` in its own PR.** There is no atomic multi-repo commit.

## Third-party licences

What this repository distributes is audited for its dependencies' licences (allowed families:
`docs/implementation/conventions.md` §6 *Third-party licences*). The report is generated, not committed:

```bash
./mvnw org.codehaus.mojo:license-maven-plugin:2.8.0:add-third-party -Dlicense.excludedScopes=test,provided
# -> target/generated-sources/license/THIRD-PARTY.txt
```

## Layout

See the umbrella's [`ARCHITECTURE.md`](https://github.com/turnbase-platform/turnbase/blob/master/ARCHITECTURE.md).

## Licence

Apache-2.0, see [`LICENSE`](LICENSE).
