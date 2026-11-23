# Pre-26 modern Forge — protocol 1, bridge 0.1.19

For the 0.1.20 Java 21 NAMED loader ranges, see [bounds, build steps and evidence](../bridge-forge-ranges/NAMED.md). The 0.1.19 pins below remain exact.

Minecraft code, native public-chat observation, and bounded common transport are
shared between the fixed ForgeGradle 1.20.1 module and a prepared-runtime builder.
Per-version code handles command result callbacks, advancement accessors, gamerules,
resource keys and event-bus changes. No Forge runtime classes are shaded.

## Build an exact named runtime

From `mc-bridge` with Gradle 8.8 and the correct Java toolchain installed
(inside the approved Docker Compose test service for acceptance builds):

```sh
umask 0002
./gradlew --configure-on-demand -PforgeRuntime=/absolute/path/to/forge-server :bridge-forge-runtime:build
```

The recorded hashes use `umask 0002`. Start with clean build directories when
reproducing them: generated directory permissions are retained in ZIP metadata.
A clean `umask 0022` build of the four alternate tuples below had identical entry
payloads but different archive hashes, and was correctly rejected. Do not replace
the manifest digest with a ledger value or relax the byte gate to hide this.

Use a trusted, complete server installation, not a game JAR, client distribution,
libraries directory, or installer JAR. This compile-only input is not launched or
modified. The builder reads the installed bootstrap shim's declared classpath and
Forge/Minecraft coordinate; it selects Java 21 for 1.20.6
and 1.21.x. It requires Mojang-named Minecraft classes, a recognized event bus,
and exactly one matching server shim. Wrong or incomplete layouts and incompatible
APIs should fail rather than produce a wider compatibility claim. Older SRG
layouts are not supported by this task: see [1.20.1](../bridge-forge-1.20.1/README.md).

Outputs are isolated at `bridge-forge-runtime/build/<mc>-<forge>/libs/`.
Use `:bridge-forge-runtime:jar` to compile an unverified candidate without a
manifest. `:bridge-forge-runtime:releaseManifest` (also part of `build`) checks
the **exact** Minecraft/Forge/Java/bridge tuple, JAR byte length and SHA-256
against the accepted cases in `tests/evidence-0.1.19.json`. The same gate applies
after reobfuscation to the fixed 1.20.1 module. Building a candidate clears
previous import metadata in that tuple's output directory, even when the JAR
is up-to-date. CI should collect only the manifest from a successful
`releaseManifest` invocation, never glob an older workspace or synthesize its own.
Both `mods.toml` and a released `manifest.json` name the **exact** MC/Forge pair. Do not publish an inclusive loader
range or reuse one pair's bytes for an unverified pair. No backend registry or
running instance is modified by either build task.

## Acceptance

Run the following **inside an approved Docker Compose test service**, with
Python 3.11+, Java, Node and test-only client dependencies available. Mount source
and prepared disposable seeds read-only; keep all generated worlds/config/mods
under container `/tmp` or test-data. Do not launch the probe or a server on the
host, mount production instance data, or change service definitions. The seed
needs an already accepted test EULA; worlds/config/mods are created from scratch:

```sh
NODE_PATH=/path/to/test-only/node_modules python3 bridge-forge-modern/tests/live.py \
  /path/to/seed /path/to/build/libs/bridge.jar /path/to/java/bin/java --players
```

When testing unpublished bytes, append `--candidate MC FORGE BRIDGE` (for
example, `--candidate 1.21.9 59.0.4 0.1.19`). The probe checks the descriptor,
installed JAR hash and actual hello; it does not need or write `manifest.json`.
Record new accepted bytes only after a real player probe and successful stop.
`tests/release_gate.sh ACCEPTED_RUNTIME REJECTED_RUNTIME` regression-tests
admission, digest drift, and stale metadata in isolated Gradle build directories.

The `--players` mode needs Node and `mineflayer@4.37.0`. Without it, the probe checks
only descriptor/manifest integrity, actual hello/ACK, telemetry, commands,
completion, the physical/panel `/say` source, unrelated output exclusion and stop.
With real loopback players it also verifies player `/say`, `/me`, ordinary chat,
selector resolution, whispers excluded despite game-client receipt, joins/leaves,
advancement display filtering and gamerules, public deaths and suppressed team
and gamerule deaths (confirmed with a scoreboard objective). The dispatcher is not
used to infer public chat from command input: observe the completed public delivery
loop and retain the server source identity only for that broadcast. Other mods
redirecting that same internal call can conflict and require separate testing.

The named-runtime task does not support Forge 49.2.13 / MC 1.20.4. Its installer
uses a shim but its patched server still contains SRG member names. Do not copy a
1.20.6 JAR or broaden its manifest to cover that gap. Legacy 1.7.10/1.12.2
and the Java 25 / 26.x lines are separate adapters.

[Exact live evidence](tests/evidence-0.1.19.json) lists only builds that completed
these assertions with real players; the digest is of the JAR installed into the
disposable server. These are single-loader, no-other-mod probes. They are not a
claim about every loader patch, third-party moderation mod, or modpack.

The sampled 1.21.x lines use different Forge event buses. Version 6 subscribes
on `MinecraftForge.EVENT_BUS`; version 7 registers on the concrete per-event
buses. Both observe player death at LOWEST priority, never request cancelled
events and never cancel events themselves. As on other loader event APIs,
a later listener at the same priority could still change the outcome. There is
no 1.21.2 Forge coordinate in the reviewed Forge Maven version list.

`tests/parity_smoke.py` additionally checked command errors, UTF-16 completion
boundaries, tick-rate/sample timing, heap/thread counters, and bounded chunk/entity
snapshots on four representative final JARs (see evidence). The 1.21.9 / 59.0.5
candidate built and passed the protocol and player assertions, but failed the
clean-exit assertion. It is **not** included among the fully accepted tuples.
The same unmodified Forge 59.0.5 server also failed to exit after saving the
world in a control run with **no mods**. A flight recording showed a remaining
non-daemon scheduler thread created by the config-file watcher. The bridge does
not terminate unrelated loader threads to mask that lifecycle problem.

On the same Minecraft 1.21.9, **Forge 59.0.4** passed two independent full
real-player runs and exited normally on both. Only that accepted exact JAR is
admitted; this result does not extend to 59.0.5 or a Forge 59 loader range.

## Older-loader samples

Four additional exact loader tuples passed the existing full `live.py --players`
probe in the `mcs-operation-tests` Docker Compose `tests` service, with networking
disabled except container loopback, Java 21.0.12.1 and disposable test seeds:

| Minecraft | Older Forge accepted | Previously accepted Forge | JAR bytes |
| --- | --- | --- | ---: |
| 1.20.6 | 50.1.0 | 50.2.15 | 40633 |
| 1.21.1 | 52.0.0 | 52.1.20 | 40633 |
| 1.21.8 | 58.0.0 | 58.1.26 | 40702 |
| 1.21.11 | 61.0.0 | 61.2.4 | 40712 |

Each produced 8 public-chat, 2 advancement, 1 public-death, 4 join and 4 leave
events, passed the suppression/client-receipt assertions, and exited with code 0
after stop. Their full SHA-256 values are in the accepted evidence ledger; no
previous tuple or hash was removed. The ledger now contains **17 accepted exact
tuples across 13 Minecraft versions**, plus the separate rejected 59.0.5 case.
These samples are not inclusive loader ranges or claims of minimum support;
other patches, including earlier 50.0.x builds, remain unverified.

Fresh isolated builds reproduced all four installed hashes with `umask 0002`.
`releaseManifest` admitted each exact Minecraft/Forge/Java/bridge/size/hash tuple;
the generated manifests were checked against both ledger and actual JAR bytes.
The existing `tests/release_gate.sh` also passed with 1.21.8/58.0.0 accepted and
1.21.9/59.0.5 rejected, covering approved bytes, digest drift, rejected tuple,
stale metadata and missing runtime libraries. No backend artifact import,
registry selection, deployment, or managed-instance integration was performed.
The extra telemetry parity probe above was not rerun on these four alternates.

The separate [0.1.20 range build](../bridge-forge-ranges/README.md) uses selected exact JARs as verified inputs. It does not relax this module’s exact 0.1.19 admission gate.
