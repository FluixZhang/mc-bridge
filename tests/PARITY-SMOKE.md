# One exact dedicated-server smoke

`parity_smoke.py` launches one **real** installed Forge, NeoForge or Fabric server. It is separate from `integration.py`, the loader-specific audits and the offline probes. It does not install software, build or publish a bridge, start a service, accept the EULA, or operate on an existing world. Use trusted loader libraries/argfiles and JARs. Supply an **already accepted test EULA** in the seed or via `--eula`. Inputs are copied, not linked. Only libraries, required launcher files, the EULA and explicitly named mod JARs are staged; seed `mods`, configs, users and worlds are not imported.

From the outer repository root, for example:

```sh
python3 mc-bridge/tests/parity_smoke.py \
  --loader neoforge --mc 1.20.4 --loader-version 20.4.237 \
  --seed test-data/bridge-integration --eula "$TEST_EULA" \
  --java /usr/lib/jvm/java-17-openjdk-amd64/bin/java \
  --manifest mc-bridge/bridge-neoforge/build/libs/manifest.json > run.json
```

For an unpublished build without a release manifest, use `--jar <path> --bridge-version <exact>` instead of `--manifest`. The installed JAR is hashed in both cases; manifest mode additionally verifies the digest. Forge/NeoForge expect the installed `libraries` tree with the exact loader's `unix_args.txt` (and the versioned Forge shim beside `libraries` when required). The NeoForge 1.20.1 fork is selected with `--loader neoforge`, even though its argfile is under `libraries/net/neoforged/forge/<mc>-<loader>/`. For Forge 26.3 / 66.1.9 the source-build manifest is `mc-bridge/bridge-forge-26-runtime/build/26.3-66.1.9/libs/manifest.json`. Fabric expects `server.jar`, `libraries`, and `.fabric/server/fabric-loader-server-<loader>-minecraft-<mc>.jar`. For Fabric API or other co-mod testing, explicitly pass `--co-mod path/to/mod.jar`; repeat for each dependency. No co-mod is assumed by default. For 26.x also pass `--player` for a real loopback player session. See `--help`.

Each run uses a fresh private temporary directory, loopback game port, private Unix socket and fresh run ID. Stdout is the JSON report, including received frames on failure; stderr carries diagnostics. Exit zero means the checks passed **and the server stopped cleanly**. Keep stdout if evidence is needed: the temporary world, libraries and logs are removed afterwards. This is filesystem/process isolation, not a network sandbox; for untrusted inputs use a separate environment. For faster repeat runs place `TMPDIR` on a fast local filesystem with room for the copied installation and use a short path for the Unix socket.

### What counts as a pass

* Exact protocol, MC, loader, loader version, bridge version and run ID in hello. Capabilities alone do not pass a test.
* Successful console commands with callback/feedback, real world change (`forceload`, summon and query an armor stand), explicit unknown-command rejection, valid completion text/range and rejection of a cursor bisecting a Unicode surrogate pair.
* Two advancing, recent post-setup telemetry samples at negotiated one-second cadence. Check measured TPS against tick count/window, positive finite MSPT, ordered JVM heap and positive nonheap/thread/uptime metrics. Require all three vanilla dimensions, numeric chunk/entity counts (positive in the loaded overworld), accurate player counts and explicit false truncation flags. This is a **small known world**: these are not requirements for every production world.
* Both IPC and physical-stdin `say` emit correctly attributed server chat exactly once; non-chat feedback and console `me` must not be emitted as chat during the observation window.
* With `--player`: offline UUID/name, finite coordinates, dimension and nonnegative integer ping in occupied telemetry, join and leave events, return to empty telemetry; public chat delivered on the game socket and observed on the bridge, a delivered private tell absent from bridge chat, and actual grant/death events attributed to the same player.

### Direct runs (source-tree build outputs, bridge 0.1.19)

| MC | Loader | Extra mod | Player | Seconds | Report |
|---|---|---|---|---:|---|
| 1.20.4 | NeoForge 20.4.237 | none | no | 30.74 | [wire frames](parity-evidence/neoforge-1.20.4.json) |
| 1.20.6 | Forge 50.2.15 | none | no | 38.64 | [wire frames](parity-evidence/forge-1.20.6.json) |
| 26.3 | Fabric 0.20.1 | none | yes | 31.90 | [wire frames](parity-evidence/fabric-26.3.json) |
| 26.3 | Fabric 0.20.1 | Fabric API 0.166.2+26.3 | yes | 49.25 | [wire frames](parity-evidence/fabric-api-26.3.json) |
| 26.3 | Forge 66.1.9 | none | yes | 26.92 | [wire frames](parity-evidence/forge-26.3.json) |
| 26.3 | NeoForge 26.3.0.114 | none | yes | 41.71 | [wire frames](parity-evidence/neoforge-26.3.json) |

All six returned zero. The reports identify the seed, JVM build and exact bridge SHA-256 (and co-mod digest if supplied). Timings include copy, startup, world creation and shutdown; they are not benchmarks. Results apply to those bytes and combinations only, not every version a manifest may allow. No player coverage is claimed for the two older versions. This is not manager/backend/UI, reconnect, moderation, load or exhaustive event coverage.

The synchronized `say` check was rerun on NeoForge 20.4.237 and Forge 66.1.9. Their reports show opposite valid wire orderings: command result before IPC chat on NeoForge, IPC chat before command result on Forge. The stdin chat follows both in each run. Separate [NeoForge fork verification](../bridge-neoforge-1.20.1/verified.json) records 47.1.106; that seed was no longer present for this rerun.
