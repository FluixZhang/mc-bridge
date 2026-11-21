# NeoForge public chat — 0.1.18

All nine versioned NeoForge artifacts include this shared source set. No Forge
adapter uses it. Hello advertises `event_server_chat` alongside `event_chat`.
Server `/say` emits `event:"chat", source:"server", message` with no `player`;
player chat, `/say` and `/me` retain their real actor and use the final component
(plain `message` plus the adapter's safe `message_legacy`).

The required mixin observes the **normal tail of the private public-chat delivery
loop** in `PlayerList`, once per broadcast, even with no recipients. It does not
observe logs, parse commands, or subscribe to both broadcast and chat decoration.
The private loop has lost its command source, so the caller marks its recipient
filter only for registry type `SAY_COMMAND` **and** a non-entity source backed by
the actual server or this adapter's IPC capture. The marker delegates all filter
calls unchanged and has no lifetime beyond this dispatch. Cancellations before
this tail and fully filtered messages do not emit. A mod which privately changes
individual recipients or rewrites the entire broadcast implementation is not a
supported substitute for vanilla public delivery. Observer exceptions are dropped
with a once-per-server warning (without message content).

## Build and verification

Build the nine existing versioned Gradle `build` tasks; the shared directory is
not itself a project. Use the regular per-module `build/libs/manifest.json` to
identify the corresponding jar. Here the four NeoGradle modules reused their
exact prebuilt NeoForm development jars and cached dependency classpaths (offline
procedure in `../EVENTS-TESTING.md`); all five 26.x builds used the matching
installed patched runtime and Java 25. All manifests were checked against the
actual jar byte count and SHA-256. No release was installed by this test.

| Minecraft | Live NeoForge runtime | Additional real player checks |
|---|---|---|
| 1.20.2 | Not run; compiled and checked private delivery ABI against 20.2.86 | — |
| 1.20.4 | 20.4.237 | — |
| 1.20.6 | 20.6.144 | — |
| 1.21.1 | 21.1.250 | — |
| 26.1 | 26.1.0.19-beta | yes |
| 26.1.1 | 26.1.1.15-beta | yes |
| 26.1.2 | 26.1.2.127 | yes |
| 26.2 | 26.2.0.95 | yes |
| 26.3 | 26.3.0.113 | yes, plus downstream cancellation fixture |

`tests/live.py` launches a disposable server using read-only `libraries`, a built
jar, a caller-provided previously accepted `eula.txt`, and the matching Java
executable. Run it inside an isolated network-disabled container with loopback
and a writable temp directory; it does not use a production world or mod set.

```sh
python3 tests/live.py /fixtures/libraries /fixtures/bridge.jar /fixtures/eula.txt /jdk/bin/java
# For 26.x only, append --player to also connect the loopback protocol player.
```

Each live run checks negotiated capabilities, physical stdin `say`, equivalent
panel IPC `command` (`say`), exact counts and absence of fake players. Console
`list`, invalid command feedback, and console `/me` are not chat. The real 26.x
clients also confirm normal player chat, player `/say`, player/console whispers,
`tellraw`, online stdin `/say`, and an IPC `/say` with `@a` expansion. They verify
reception independently on the game socket and assert the exact allowed set on
IPC. For the cancellation regression build `tests/cancel-fixture/build.py` per
its usage, then run the 26.3 `--player` probe with `CANCEL_FIXTURE` pointing to
that separate test jar. The fixture cancels **inside** `PlayerList` delivery and
sends a private acknowledgement to the test player; neither the cancelled `/say`
nor the acknowledgement may appear on IPC. Result hashes and observed chat
records: [`tests/evidence-0.1.18.json`](tests/evidence-0.1.18.json).

## Loader range parity (0.1.19 for the four pre-26 modules)

Both packaged mod descriptors now use the same inclusive NeoForge patch bounds
as the MCS release manifest. This narrows manual mod loading to the range MCS
already selects; it does **not** promise compatibility with a new game version
or claim that every patch has been run. After building, run
`python3 bridge-neoforge-chat/tests/ranges.py` from the project root to compare
both kinds of metadata and check artifact sizes and hashes for all nine JARs.

| Minecraft | Inclusive loader range | 0.1.19 verification |
|---|---|---|
| 1.20.2 | 20.2.86–20.2.93 | **failed** live startup on 20.2.93: Mixin `Args$1` class not found, no IPC hello |
| 1.20.4 | 20.4.167–20.4.253 | live server chat smoke on 20.4.237 |
| 1.20.6 | 20.6.115–20.6.144 | live server chat smoke on 20.6.144 |
| 1.21.1 | 21.1.1–21.1.265 | live server chat smoke on 21.1.250 |

The five 26.x artifacts retain their existing exact-pair contracts and version
0.1.18. [Smoke result hashes and chat records](tests/evidence-0.1.19.json)
identify the tested artifacts. No artifact was deployed.

## NeoForge 1.20.2 startup fix — 0.1.20

The failed 0.1.19 result above is historical, not a supported live result. The
1.20.2 module now reuses the 1.20.3 `ClassicChatMixin`: `@ModifyArg(index = 1)`
changes only the recipient predicate, with source/type captured by the loader's
MixinExtras `@Local`. It preserves the shared completed-delivery observer and
avoids generating `org.spongepowered.asm.synthetic.args.Args$1`, which FML
1.0.16 could not load. MixinExtras 0.3.1 is compile-only; NeoForge supplies it.
Other bundled modules retain their existing bridge versions and mixins.

The release version is set **before** shared resource configuration, so both mod
descriptors, hello, the JAR manifest and release selector agree on **0.1.20**.
The selector remains `>=20.2.86 <=20.2.93`, with Minecraft exactly `1.20.2`.

Both endpoints **20.2.86 and 20.2.93 passed** two independent disposable-server
probes on Ubuntu OpenJDK **17.0.20.1**:

- `tests/live.py`: hello/capabilities, physical stdin and panel IPC `/say` exactly
  once, no fake player; console `/me`, `list` and invalid feedback excluded.
- `tests/parity_smoke.py`: 17 IPC frames each; command success/failure, completion
  ranges/invalid cursor, telemetry/tick/JVM/dimension checks, and both server chat
  paths. Both servers exited 0. No player was connected.

All server/installer-processor execution used one-shot Compose `tests` runs in
`/data/srv/mcs-operation-tests`, with no network or published ports. Sources and
runtime libraries were read-only during probes, worlds were fresh container
`/tmp` scratch, and a previously accepted **test** EULA was copied unchanged.
No production instance, world, service, deployment or EULA was changed.

Artifact: `bridge-neoforge-1.20.2/build/libs/mc-bridge-neoforge-1.20.2-0.1.20.jar`
(37,364 bytes), SHA-256:
`b3208edfb7ac9dbc8091a9db326cde7b5ba16447b723a6fd49d83aa5324dc067`.
[Full machine-readable evidence](tests/evidence-0.1.20.json) records both hello/chat
reports, parity frames, fixture isolation, installer hashes and raw log paths.

The focused build retained Java compilation, resource processing, JAR packaging
and selector generation against the cached exact 20.2.86 development classpath;
a fresh network-resolved NeoGradle build was not attempted. Repeat the packaged
regression with `python3 bridge-neoforge-chat/tests/neo1202.py` after building,
and run `python3 bridge-neoforge-chat/tests/ranges.py` for cross-module metadata
parity. Both checks passed; an incremental rebuild retained the same JAR hash.

Still untested here: player login/chat/death/advancement, downstream cancellation
on 1.20.2, intermediate patches .87–.92, other mods, backend/UI routing and
artifact import. Endpoint startup and server-chat success do not imply those
integrations were exercised.
