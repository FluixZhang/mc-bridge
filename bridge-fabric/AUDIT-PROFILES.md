# Fabric 0.1.19 profile verification

The three release JARs share one adapter. Independent profile metadata prevents
selecting a Java 17-era Fabric/Mixin build for Java 25. Each profile names
actual Minecraft releases, not every patch number below the next major. All
endpoints are **inclusive support-policy bounds**, not assertions that every
older Loader fails. Fabric Meta publishing a loader/MC profile is not evidence
that the game can run it.

## What changed in telemetry

- ServerPlayer latency in 1.20/1.20.1 is a field; subsequent releases read
  latency from the connection. If neither is available, omit `ping`, never
  substitute zero. Measured zero loopback latency is valid.
- Use `ServerPlayer.method_51469` on intermediary servers for the world; newer
  versions no longer expose `Entity.method_37908`. A live 1.21.11 player had
  coordinates but no dimension, and the overworld showed zero players, before
  this change.
- Use `ChunkSource.method_14151` for `getLoadedChunksCount`. The former
  `method_17301` is not this API and disappears in newer 1.21 releases. Before
  the fix, an otherwise working 1.21.10 core audit omitted `loaded_chunks`.

## Reproduce

From `mc-bridge`, run `./gradlew --configure-on-demand :bridge-fabric:build`.
The `fabricProfilesProbe` checks all three packaged mod descriptors, predicates,
release manifests and hashes. `fabricNativeMessageProbe` includes both ping
shapes and an unknown shape. `tests/advancement_death_shape.py` additionally
checks the intermediary accessors; these mapping checks passed for **all 19**
1.20/1.21 releases. Static checks are not event or gameplay evidence.

For an empty-server core run, provide the official matching vanilla server
bundler, Java, an accepted **test** EULA, and a flat `loader/` classpath of JARs
from Fabric Meta's server profile (including the matching intermediary JAR
before 26.x). This example starts a disposable server, not a managed instance:

```sh
cd bridge-fabric
python3 tests/runtime_audit.py --mc 1.21.10 --loader-version 0.20.1 \
  --bridge-version 0.1.19 --bridge build/libs/java21/mc-bridge-fabric-java21-0.1.19.jar \
  --server "$FIXTURE/server.jar" --loader-dir "$FIXTURE/loader" --java "$JAVA21/bin/java" \
  --eula "$TEST_EULA" --output "$SCRATCH/new-report.json"
```

For real 1.20/1.21 players, run `tests/legacy_chat_audit.py` as in
[AUDIT-LEGACY-CHAT](AUDIT-LEGACY-CHAT.md) with the corresponding release JAR,
`--bridge-version 0.1.19 --loader-version VERSION --gameplay --team-death`.
For a 26.x real player, use the core command with `--gameplay --player`. The
server is loopback-only with test offline identities; none of these tests
install into an instance or verify account signatures.

## Evidence

The final JARs passed on **all 24 Minecraft releases** in these profiles: 19
empty-server core runs and 5 real-player/gameplay runs. The five player cases
were 1.20.1 and 1.20.2 on Loader 0.14.21, 1.21.8 on 0.18.3, 1.21.11 on
0.16.14, and 26.3 on 0.18.4. In particular the older ServerPlayer field, newer
intermediary connection and named Java 25 player accessors all produced a real
`ping` sample. The other 19 cases used 0.19.3 or 0.20.1. They did **not** run a
player through every Minecraft/Loader combination.

In a separate run the [shared parity smoke](../tests/parity_smoke.py) passed on
26.3 / Loader 0.20.1 with an offline player; [raw frames](tests/evidence/019-26.3-shared-parity.json)
include the occupied player/dimension snapshot and public/private echo checks.
This brings the total to **25 tested combinations on 24 distinct MC releases**.

[`tests/evidence/019-profiles.json`](tests/evidence/019-profiles.json) records
actual MC, Loader, JVM, release and server hashes, command feedback, completion
ranges, telemetry and event counts. Generate the compact table from raw reports
with `python3 tests/summarize_profiles.py "$SCRATCH"/report-*.json`. It rejects
failures and reports from a JAR other than the current build.

`empty-server/core` means negotiated IPC, real command success/rejection,
completion and measured world/tick telemetry, **not** player or event delivery.
`real-player/gameplay` also exercises public player/console/IPC chat, private
exclusions, join/leave, visible and suppressed advancement/death cases,
including team restrictions. Occupied telemetry is checked, not inferred from
hello. The legacy harness also rejects fractional/overflow cursor requests.
Evidence is sampled by combination, **not** an exhaustive test of all loader
patches, Fabric API versions or co-mods. Earlier real-server reports under
`tests/evidence/018-*` are historical, not evidence for these JAR hashes.
