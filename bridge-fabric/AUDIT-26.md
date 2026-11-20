# Fabric 26.x / Java 25 audit — 2026-11-19

**Historical: 0.1.14 / 0.1.15 only.** For 0.1.16 native chat and real-player evidence see [AUDIT-NATIVE.md](AUDIT-NATIVE.md). The reproduction command below refers to the 0.1.15 revision of the harness.

## Finding and immutable fix

0.1.14 genuinely starts and operates on the tested 26.x runtimes, but is **not fully
correct**: `executeCommand` reported success when the result callback never ran.
Brigadier unknown-command rejection produces feedback without that callback on
26.1 and 26.3. 0.1.15 requires both `callbackReceived` and `success`; a missing
callback no longer invents success. Valid zero-result `list` remains successful.
The Java bytecode target and mod loader metadata remain unchanged. The 0.1.15 MCS release manifest targets `>=26.1 <27`: older installations keep their previous preferred artifact rather than inheriting untested command-result semantics.

- New artifact: `build/libs/mc-bridge-fabric-1.18plus-0.1.15.jar`
- Artifact ID: `mc-bridge-fabric-1.18plus-0.1.15`
- Size: **36,812 bytes**
- SHA-256: `de24f1a64da0d8b41870ec4b3ef9009be667a4928325a1f0c5f82b094e84fc25`
- Generated metadata: `build/libs/manifest.json`
- Original 0.1.14 JAR remains unchanged, SHA-256
  `47470eea9a39e08779861559eaddb62d59519eafe9fd365e4968b50367155ab1`.

## Read-only installed-instance audit

Only the launcher/server/bridge JAR contents were inspected or copied from
`/data/srv/mcs/data/instances/fabric-26-1`; that instance was not launched,
configured, upgraded, or otherwise mutated.

- Installed bridge metadata says **0.1.13**, not 0.1.14. Its SHA-256 is
  `30f4e3ab06ad5faa538f3249e9b62e59399dfd76735862dcc381fb356fb17f2b`.
- Launcher `install.properties`: Minecraft **26.1**, Fabric Loader **0.20.1**.
- Server `version.json`: Minecraft **26.1**, `java_version: 25`.
- The 26.1 test used a byte-for-byte copy of this server JAR, SHA-256
  `98ab064389a8b34d48ac3d4c5ed858dd9433d0dfd1a12e1cbbda916448d92994`.

## Executed final-artifact verification

Build command (from repository root):

```sh
TMPDIR=/data/srv/mcs/data/verification/fab15 \
.tools/gradle-8.8/bin/gradle \
  -Djava.io.tmpdir=/data/srv/mcs/data/verification/fab15 \
  -p mc-bridge --max-workers=2 :bridge-fabric:build
```

**PASS**: compile, JAR/manifest, 24-assertion published-1.20.4-API message probe,
and separate no-API probe. These Java 17 probes still use marked Minecraft
stand-ins; they are not the Java 25 server evidence below.

All four final-artifact server runs used **Temurin 25.0.5+8**, **Loader 0.20.1**,
fresh worlds, private Unix sockets, loopback game listeners, no RCON/query, and
no production credentials or configuration. All exited **0** after `stop`.
Raw wire evidence, input hashes, and runtime directory paths are retained in
`tests/evidence/`:

| Minecraft | Fabric API | Evidence | Result |
|---|---|---|---|
| 26.1 | absent | `015-26.1-no-api.json` | PASS |
| 26.1.1 | 0.145.4+26.1.1 | `015-26.1.1-api.json` | PASS |
| 26.1.2 | 0.155.2+26.1.2 | `015-26.1.2-api.json` | PASS |
| 26.3 | 0.166.2+26.3 | `015-26.3-api.json` | PASS |

Each run asserts actual hello version/capabilities, measured TPS/MSPT after at
least three seconds, all three dimension IDs with chunk/entity counts, empty
player telemetry, successful `list` and `time set day` with captured output and
result callbacks, and completion text/range. The unknown command
`mcs_audit_nonexistent_command` must return `success:false`, `result:0`,
`callback_received:false`, and nonempty error output. This regression was not
asserted by the initial 0.1.14 smoke runs; those runs cannot establish command
error correctness.

The optional chat capability is present only in the API-equipped runs. Its
registration uses the actual loaded Fabric event implementation, not a version
number or manifest inference.

Reproduction (provide the matching bootstrap launcher and published server/API
JARs; output must be new; reuse only an already accepted **test** EULA):

```sh
TMPDIR=/data/srv/mcs/data/verification/fab15 \
python3 mc-bridge/bridge-fabric/tests/runtime_audit.py \
  --server /path/to/server.jar --launcher /path/to/bootstrap-launcher.jar \
  --bridge mc-bridge/bridge-fabric/build/libs/mc-bridge-fabric-1.18plus-0.1.15.jar \
  --java /path/to/jdk25/bin/java --eula /path/to/accepted-test-eula.txt \
  --mc 26.3 --api /path/to/fabric-api-0.166.2+26.3.jar \
  --output /path/to/new-evidence.json
```

For the no-API case, omit `--api`. The script creates its own fresh runtime
under `TMPDIR`; never run it in an instance directory. Server logs are retained
in the evidence's `workdir`. No import, installation into managed instances,
deployment, or commit was performed.

## Actual mapping/API checks

The 26.x loader reports `Mappings not present!`; these game JARs already use
Mojang names. Java 25 `javap` on the unpacked **26.1, 26.1.2 and 26.3** server
JARs confirmed the existing bridge candidates, including:

- `MinecraftServer.tickServer(BooleanSupplier)` (the live tick samples additionally
  demonstrate execution of the named mixin hooks).
- `Player.getGameProfile()`, `Entity.getX/getY/getZ()`, `ServerPlayer.level()`.
- `ResourceKey.identifier()` rather than the older `location()`.
- `CommandSourceStack.withSource(CommandSource)` and
  `withCallback(CommandResultCallback)`; `CommandResultCallback.onResult(boolean,int)`.
- `CommandSource.sendSystemMessage(Component)` and
  `PlayerChatMessage.signedContent()` / `decoratedContent()`.

The audit disassemblies are in `build/audit/apis-*.txt`. 26.1.1 is covered by the
executed server probe, not a separately claimed disassembly. Compiling the bridge
as Java 17 bytecode remains valid; it does **not** mean Minecraft 26.x can run on
Java 17. These server tests explicitly used Java 25.

## Limitations and failed setup attempts

- No real player joined or chatted. These runs do not prove live player presence,
  signed-chat delivery, `/say`/`/me`, cancellation, or private-message routing.
  Event registration and API shape are proven; player event behavior is not.
- An initial 26.3 run copied an old non-bootstrap launcher without its supporting
  libraries and failed before loading Fabric. A matching official bootstrap
  launcher fixed this test setup error.
- Fabric API **0.155.2+26.3** failed before bridge initialization in its own
  `fabric-entity-events-v1` `LivingEntityMixin` (`onSleep` requires
  `CallbackInfoReturnable`). **0.166.2+26.3** passed. A `+26.3` artifact suffix alone
  is insufficient compatibility evidence. No third-party API code was patched.
- Final 0.1.15 was not live-tested across the historical 1.18–1.21 range. Missing
  callbacks now conservatively report failure rather than guessing success.
- Early audit directories were created in `/tmp`; after the disk-space warning,
  all new runtime directories used the designated data-volume verification path.
  Cleanup/relocation of earlier directories is coordinated by the parent.
