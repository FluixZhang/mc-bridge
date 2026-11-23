# Forge 26.x native bridge (Java 25)

`pairs.json` pins one installer shim per verified Minecraft/Forge pair. An unlisted shim is rejected, even for a nearby patch release. Each build emits its own JAR and exact-pair manifest. Forge 26 uses the unobfuscated Minecraft server and Forge EventBus 7. No NeoForge API or ForgeGradle mappings are on the compile classpath. The shared public-chat observer lives in `bridge-neoforge-chat` but references only Minecraft and Mixin APIs.

## Build one exact pair

Use a disposable server installation from the official Forge installer (`--installServer`). Verify the installer against its upstream checksum. The build verifies the pinned bootstrap shim SHA-256 and every compile library against the shim's SHA-256 list, including the patched server. It reads but does not modify the installation. No game, loader or fixture binaries are bundled in the bridge.

Example, from `mc-bridge` (Gradle 8.8 under Java 17 or 21, separate Java 25 compiler):

```sh
export JAVA25_HOME=/path/to/jdk25
seed=/path/to/forge-26.3-66.1.9-server
pair=26.3-66.1.9
./gradlew --configure-on-demand -Pforge26Runtime="$seed" \
  :bridge-forge-26-runtime:clean :bridge-forge-26-runtime:build
out=bridge-forge-26-runtime/build/$pair/libs
```

## Prove runtime behavior

```sh
python3 bridge-forge-26-runtime/tests/live.py "$seed" \
  "$out/mc-bridge-forge-$pair-0.1.19.jar" /path/to/accepted/eula.txt "$JAVA25_HOME/bin/java"
```

The probe starts one loopback server with a fresh world, a preaccepted EULA, and test players. It checks the exact hello, command execution and completion, physical/panel `say`, public and private player chat, join/leave, and visible versus hidden deaths and advancements. Deaths are sampled on the unrestricted broadcast path in `ServerPlayer.die`, not on individual damage or generic system messages. A second IPC connection checks the shared command-result and telemetry parity contract without starting a second JVM. Use `tests/parity_smoke.py --player` if only that contract needs testing.

Results are per **MC + Forge + Java + bridge SHA-256**. Tests do not imply compatibility with neighboring builds or arbitrary co-mods. Nothing is deployed.

## Verified scope (bridge 0.1.19)

| Minecraft | Exact Forge builds tested |
|---|---|
| 26.1 | 62.0.0, 62.0.9 |
| 26.1.1 | 63.0.0, 63.0.1, 63.0.2 |
| 26.1.2 | 64.0.0, 64.1.6 |
| 26.2 | 65.0.0, 65.1.6 |
| 26.3 | 66.0.0, 66.1.9 |

See `tests/evidence-0.1.19.json` for the exact JAR and fixture hashes and measured results. With only these manifests, the backend selector matched **11 distinct Forge builds across 5 Minecraft releases**, out of 72 catalog candidates. The other 61 builds remain unverified and unselected. The table is a list of pins, not version ranges.

The [0.1.20 closed-range releases](../bridge-forge-ranges/README.md) use these exact artifacts as verified inputs; this module still produces exact 0.1.19 releases.
