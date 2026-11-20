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
