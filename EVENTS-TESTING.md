# Event release 0.1.14 — focused verification

## Built artifacts (owned modules)

All six NeoForge/legacy Forge modules below were rebuilt by Gradle successfully;
`BUILD SUCCESSFUL in 29s`, `32 actionable tasks: 31 executed, 1 up-to-date`.
Fabric was built in the same invocation, but has since been handed to a separate
Fabric-chat agent and is **not a final artifact/capability claim in this report**.
Modern Forge 1.20.1 belongs to a separate agent and is not covered here.

| Module | JAR under module `build/libs/` | Bytes | SHA-256 |
| --- | --- | ---: | --- |
| bridge-neoforge | mc-bridge-neoforge-1.20.4-0.1.14.jar | 29892 | `4a77792e7a7415d10133135710fff9691d9d511b7c281193a0700e8be8e792bc` |
| bridge-neoforge-1.20.2 | mc-bridge-neoforge-1.20.2-0.1.14.jar | 29920 | `38f1daabb6fed067a0593cb455ad2c4c494805061f6487b9e9b93f045ab3b927` |
| bridge-neoforge-1.20.6 | mc-bridge-neoforge-1.20.6-0.1.14.jar | 30087 | `6d3a209ac9eb1f11ca8629be0ffdc68f6c10e3cb4bec041b52df80f6e3a438d8` |
| bridge-neoforge-1.21 | mc-bridge-neoforge-1.21.1-0.1.14.jar | 30081 | `2716dd34752365befee8cfed5a97df800ef3f1f084e9e317c14f9cf47e2dbc6f` |
| bridge-forge | mc-bridge-forge-1.12.2-0.1.14.jar | 2218802 | `e977d7f5575b460f49f103df0e16326b427768acc3ecda896012fc327a9f48a0` |
| bridge-forge-1.7.10 | mc-bridge-forge-1.7.10-0.1.14.jar | 2217414 | `1ee9efbea83a3e5a73a4782052d18fadb0f10fb4c9da6921f13da3450fd46327` |

For each, its sibling `build/libs/manifest.json` was regenerated and independently
checked against the actual JAR's SHA-256, byte count and bridge version. Use those
per-module manifests, not the old root prototype `manifest.json`. Existing MC,
loader-version and Java compatibility ranges were not broadened by event work.

### Build caveats and exact fallback

Normal offline builds hit pre-existing dependency/cache problems, not event source
errors: NeoGradle deletes a cache output before refusing an offline download, and
then attempts to fetch all client/native assets; the new modern-Forge module also
had uncached dynamic dependencies during its early configuration. User changes to
that module/settings were preserved.

The successful build used:

```sh
cd mc-bridge
./gradlew --offline --configure-on-demand --max-workers=2 \
  -I /tmp/bridge-event-tests/cached-compile.init.gradle \
  :bridge-neoforge:build :bridge-neoforge-1.20.2:build \
  :bridge-neoforge-1.20.6:build :bridge-neoforge-1.21:build \
  :bridge-fabric:build :bridge-forge:build :bridge-forge-1.7.10:build
```

The temporary init script reused **each module's exact existing**
`build/neoForm/**/steps/packRecomp/output.jar`, disabled only generation/run tasks,
and kept Java compilation, resource processing, JAR packaging and release manifests.
Compile dependencies were selected by exact coordinates from each NeoForge userdev
`config.json` and matching Minecraft metadata, with FML **1.0.16 / 2.0.17 / 3.0.45 /
4.0.29** respectively. An earlier broad-cache classpath correctly failed on wrong
class-file versions; it was discarded. Sixteen Mojang input artifacts were also
independently checked against their metadata SHA-1. No cached or source build file
was edited merely to force success. Raw build log: `/tmp/bridge-events-build.log`.

## Runtime probes actually executed

Only one-shot `docker compose run --rm --no-deps tests ...` invocations from the
existing approved `/data/srv/mcs-operation-tests` service directory were used.
Overrides were passed on stdin: network disabled, no ports, read-only root/source/
JDK/dependency mounts, writable `/tmp/bridge-event-tests` scratch, no production
volumes. No Minecraft or Java server was launched on the host, and no production
service/container/data was changed. Test containers were automatically removed.

### Payload and queue assertions (31)

`tests/EventProbe.java`, compiled with `javac --release 8`, ran in Java 17.0.20.1:

- Modern and legacy `EventFrames`: whitelist and required-field checks, unknown
  families rejected, timestamp, finite coordinates only, caller objects unmodified,
  bounded text, supplementary-character clipping (12 assertions each).
- Both transports: pre-ACK events dropped, a 1,000-event flood bounded to 64 queued
  frames, nonblocking legacy producer even without an output stream, command queue
  and negotiated session retained under event overload, session-local queues (7).

### Full socket contract probe (20 event frames)

`tests/events.py` launched separate modern and legacy test entry points, with a
fake backend bound to a private UDS inside the test container:

- Modern core/transport: actual Java **17.0.20.1**.
- Legacy core/transport: actual Eclipse Temurin **1.8.0_402**, including its JNA UDS
  transport. A separate `LegacyEventProbe` prevents Java 8 from loading Java 17
  adapter interfaces. This is not a Java-17 emulation of the Java-8 bridge.
- Both: exact hello capabilities/version, pre-ACK drop, five family frames, intact
  UTF-8/quotes/newlines, epoch timestamps and identity, unknown family suppressed,
  command response after events, reconnect with identical hello/run ID, no event
  replay before or after replacement-session ACK, five fresh replacement events,
  clean process exit.

Machine-readable evidence: `tests/events-evidence.json` (5 + 5 events per transport).
Raw probe log: `/tmp/bridge-event-tests/probe.log`.

### Minecraft components and legacy compatibility (18 assertions)

- `ComponentStyleProbe`: actual NeoForge 20.4.237 / Minecraft 1.20.4 development
  component classes and rebuilt adapter, inside Compose, **without constructing a
  server/world**. Standard color/bold/italic inheritance, exact visible plain-text
  fallback and click-action omission passed (5 assertions).
- `LegacyGsonProbe`: actual Java **8u402 + Gson 2.2.4** (Minecraft 1.7.10's Gson API),
  Unicode, optional legacy-style field, unknown-event rejection and presence passed
  (4 assertions). No unsupported `JsonArray.add(String)` API was introduced.
- `LegacyHooksProbe`: Java 8u402 + Gson 2.2.4, **named-member fixture objects** (not a
  Minecraft server), real `LegacyPlayerEvents` and core/session queue. Chat/presence,
  cancellation, `showDeathMessages`, `announceAdvancements`, display announcement
  filtering and death/advancement extraction passed (9 assertions).

The component probe printed a Log4j local-hostname warning because the test service
has networking disabled. It still completed all five assertions and exited 0. No
network access was enabled to suppress the warning.

Raw supplementary log: `/tmp/bridge-event-tests/styles.log`.
Total: **49 focused assertions plus the 20-frame socket/reconnect scenario**.
`git diff --check` also passed.

## Capability/source coverage, not a full live-version claim

| Loader sources | Event families installed |
| --- | --- |
| NeoForge 20.2 / MC 1.20.2 | chat, join, leave, uncanceled player death, completed chat-announced advancements |
| NeoForge 20.4 / MC 1.20.4 | same five |
| NeoForge 20.6 / MC 1.20.6 | same five (modern tick API) |
| NeoForge 21.1 / MC 1.21.1 | same five (shared modern source) |
| Forge 1.12.2 | same five, reflective SRG/MCP extraction |
| Forge 1.7.10 | chat, join, leave, uncanceled player death; no advancement capability |

NeoForge and legacy Forge honor death/advancement broadcast gamerules. NeoForge
exports optional bounded safe standard-color legacy fields alongside plain text;
legacy Forge currently exports plain text only. Canceled event filtering uses LOWEST
priority, with the same-priority later-cancellation caveat in `EVENTS.md`.

## Explicitly incomplete integration

- No fresh dedicated-server/player login/chat/death/advancement E2E was executed on
  any Minecraft/loader version during this task. The source matrix above is compiled
  hook coverage, **not new live verification of every compatible loader patch**.
- Component-style runtime verification used 1.20.4; other NeoForge component methods
  were compile-checked against their exact development JARs, not all runtime-tested.
- Legacy gamerule extraction was fixture-tested; real obfuscated/SRG game-event
  delivery across the legacy version ranges remains a dedicated-server integration
  check for the parent. Existing old release integration evidence is not relabeled.
- Backend persistence, live routing, frontend rendering, artifact import, deployment,
  modern Forge and final Fabric chat integration belong to the parent/other agents.
- No loader capability should be inferred from build success or bridge version.
  Inspect the actual negotiated hello; events are best-effort and can have gaps.
