# Forge 1.20.1 adapter — build-verified, runtime unverified

This separate module targets **Minecraft 1.20.1 / Forge 47.3.0 / Java 17**.
It does not replace `bridge-forge` (Forge 1.12.2), register an in-game `/bridge`
command, or change backend routes. Its bridge version is **0.1.14**, matching
this checkout's other adapters; the wire protocol remains **1**.

The adapter bundles `bridge-common` and sends player events through
`BridgeCore.emitEvent` and the existing `EventFrames` encoder, rather than
introducing another event schema or transport. It hooks chat, login, logout,
player death, and player-facing advancement events. Chat/death handlers run at
Forge's LOWEST priority and skip events canceled when the handler runs; later
handlers at that priority can still change the final outcome. Advancements
without a display or with chat announcements disabled are omitted. Events are
live-only/best-effort under the common transport's negotiation and queue rules.

Command execution/completion and bounded player/dimension telemetry are adapted
from the existing 1.20.2 adapter. Minecraft 1.20.1 uses the three-argument command
result callback, `ServerPlayer.latency`, and pre-1.20.2 advancement accessors.
No gameplay/network behavior is established by compilation alone.

## Build

From the parent MCS checkout:

```sh
JAVA_HOME=/usr/lib/jvm/java-17-openjdk-amd64 \
  .tools/gradle-8.8/bin/gradle -p mc-bridge --max-workers=2 \
  :bridge-forge-1.20.1:build
```

Alternatively, from `mc-bridge`, use its Gradle 8.8 wrapper with the same task.
ForgeGradle **6.0.36**, official mappings **1.20.1**, and Forge **47.3.0** are
pinned. Dependency preparation downloads upstream development artifacts; an
initial four-minute attempt timed out during preparation, and a subsequent
build succeeded in **5m 8s**. Gradle's `test` task reported **NO-SOURCE**.

The successful build executed `compileJava`, `processResources`, `jar`,
`reobfJar`, and `releaseManifest`. The manifest task depends on reobfuscation so
its digest describes the runtime artifact. Archive inspection found:

- `META-INF/mods.toml` with bridge version `0.1.14`, Minecraft `[1.20.1]`, and
  Forge `[47.3.0]`.
- The Forge adapter and bundled common transport, including `EventFrames.class`.
- Adapter class-file major version **61** (Java 17) and SRG-remapped Minecraft
  method references in the final JAR.

The inspected build produced:

- `build/libs/mc-bridge-forge-1.20.1-0.1.14.jar`
- Size: **28,594 bytes**
- SHA-256: `b97bd30966323ae4b97cfdcd9a8b2650c7daed2f84511021075d3b58b21ab1f7`
- `build/libs/manifest.json`, with the same digest and size.

These identify this build only; rebuilding after shared-source changes can
produce a different digest.

## Remaining verification / release limits

**No dedicated server was launched, no IPC session or player event was exercised,
and no artifact was deployed or imported.** Startup/mod discovery, negotiated
hello, real command results/completions, live telemetry, all five event hooks,
cancellation interactions with other mods, and shutdown/reconnect still need
isolated runtime verification before publishing a supported release. The exact
loader pin is a build target, not evidence of runtime compatibility; no Forge
47.x compatibility range is claimed.

The common protocol is a privileged private Unix-domain socket interface, not
an authenticated player gateway. Retain restrictive socket/directory permissions
and use the common `MCS_BRIDGE_SOCKET` / `MCS_BRIDGE_RUN_ID` launch contract.
Missing settings disable the bridge. Never install both the 1.12.2 and 1.20.1
artifacts into one instance; they intentionally share mod ID `mcs_bridge` and
target different Minecraft runtimes.
