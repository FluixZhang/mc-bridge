# Fabric native player and server events — 0.1.18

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

`build/libs/mc-bridge-fabric-1.20plus-0.1.18.jar` and sibling `manifest.json` are
produced by `:bridge-fabric:build`. Manifest selectors: `>=1.20 <1.22` and
`>=26.1 <27`; Java 17 bridge bytecode (use the Java version required by the
game itself). Manifest selectors are not a list of runtime-tested patch versions.
The standalone `fabricNativeMessageProbe` runs as part of `check`.

- [0.1.18 console `/say` and advancement display gameplay verification](AUDIT-CONSOLE.md)
- [0.1.17 public death and advancement gameplay verification](AUDIT-GAMEPLAY.md)
- [1.20.x/1.21.x no-API real-player verification](AUDIT-LEGACY-CHAT.md)
- [26.x runtime matrix, real protocol player and cancellation](AUDIT-NATIVE.md)
- [Historical 0.1.15 command and telemetry audit](AUDIT-26.md) — does not verify
  the native implementation. Earlier artifacts are unchanged.
