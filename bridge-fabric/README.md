# Fabric server bridge

0.1.21 candidate JARs retain the three Loader/Mixin floors below but accept later
0.20.x patches in `fabric.mod.json`. Installer selectors still stop at 0.20.1.
The live reports below describe the original 0.1.19 bytes, not these candidates.

Install the server-side bridge JAR; **Fabric API is not required**. There is no
Fabric message listener or API fallback. `event_chat` means the native hook is
installed; check the negotiated hello, not just the JAR name or MC version.

The Mixin targets the shared `PlayerList` public player-chat broadcast in named
and intermediary namespaces. At normal method completion it observes the player
and original message content. Vanilla public chat and player `/me` and `/say`
converge there, so no separate command or per-recipient listener is needed.
Before advertising `event_chat`, the adapter checks the marker placed by the
plugin after finding the injected call and resolves the message getter. A
missing shape does not grant a capability; presence and telemetry are separate.

`event_server_chat` is advertised alongside `event_chat` only when the plugin
finds both the private delivery tail and one matching call in the command-source
overload. At that call it tags the recipient predicate only for vanilla's
`say_command` chat type, with no source entity and the real server output or the
bridge’s own IPC output sink. The wrapper delegates filtering unchanged. No event
is emitted at the callsite. Only a tagged delivery reaching the original private
method tail emits `event: "chat", source: "server", message: …` with no `player`.
A veto that returns early from the private method produces no frame, even when
the outer command reports success.

The server `message` is the plain, decorated broadcast body: for example
`say hello @a` includes the resolved player names, not the selector. A player
`/say` is still a single player chat with the original message content. The
panel should not synthesize a second event from command success.

- Private whispers, team chat, command input, console `/me`, generic system text,
  overlays, death and advancement announcements are **not** public player chat.
- A mod vetoing a message upstream prevents observation. Mods replacing or
  bypassing this broadcast may not be captured. This is not a guarantee about
  which recipients saw a message or all possible interactions between mods.
- Wire shape and backpressure remain [protocol 1](../EVENTS.md). No log parsing,
  new permission scope, new event family or chat modification is involved.

## Deaths and advancements

Starting with 0.1.17, the server bridge also probes for `event_player_death`
and `event_player_advancement` independently of chat. Only unrestricted death
announcements produce a death event (`message`); a disabled death-message
gamerule or team-restricted audience must not leak a death to IPC. Advancement
events carry `advancement_id` and, when readable, vanilla display `title` and
`description` as plain server-rendered text. They are for public completion announcements only:
no partial criteria, silent recipe unlocks, or announcements disabled by a
gamerule. Neither hook parses console text. If a runtime does not match a hook,
that capability stays out of hello; the others do not depend on it.

## Artifact and verification

`:bridge-fabric:build` packages the same Java 17 bytecode in three disjoint
profiles. Use the JAR **beside the manifest**; the game JVM requirement, exact
Minecraft releases and Loader floor agree in both. The manifest has the narrower
upper bound in the table; the descriptor allows later 0.20.x patches. Combining the
intervals into one release manifest would allow nonsensical cross-products
(e.g. the 1.20-era Loader or Java 17 on 26.3).

| Release manifest (under `build/libs/`) | Minecraft releases (inclusive) | Java minimum | Fabric Loader interval (inclusive) |
|---|---|---:|---|
| `manifest.json` | 1.20 through 1.20.4 | 17 | 0.14.21–0.20.1 |
| `java21/manifest.json` | 1.20.5, 1.20.6, 1.21 through 1.21.11 | 21 | 0.16.14–0.20.1 |
| `java25/manifest.json` | 26.1, 26.1.1, 26.1.2, 26.2, 26.3 | 25 | 0.18.4–0.20.1 |

These are supported **selection** bounds, not proof of every Loader/MC pair
or a claim that older Loaders cannot work. No snapshots or future patches are
included. `check` runs `fabricProfilesProbe` against the packaged descriptors,
Fabric's version-predicate implementation, manifest digests and sizes; the
native message probe exercises wire behavior without a game. The runtime
[evidence](AUDIT-PROFILES.md) distinguishes real console/telemetry checks from
real-player event tests.

0.1.19 uses the actual connection latency (or ServerPlayer latency on
1.20/1.20.1), resolves the newer intermediary player-world accessor, and reads
loaded chunks from the chunk source's count rather than an obsolete accessor.
Completion rejects fractional/overflow cursors instead of coercing them into
a UTF-16 offset.

- [0.1.18 console `/say` and advancement display gameplay verification](AUDIT-CONSOLE.md)
- [0.1.17 public death and advancement gameplay verification](AUDIT-GAMEPLAY.md)
- [1.20.x/1.21.x no-API real-player verification](AUDIT-LEGACY-CHAT.md)
- [26.x runtime matrix, real protocol player and cancellation](AUDIT-NATIVE.md)
- [Historical 0.1.15 command and telemetry audit](AUDIT-26.md) — does not verify
  the native implementation. Earlier artifacts are unchanged.
