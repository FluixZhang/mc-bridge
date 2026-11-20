# Protocol 1 live game events

This is the final bridge-side wire contract for backend and loader integration.
Existing telemetry, commands, completions and hello ACK are unchanged. Event support
is additive; old bridges with no event capabilities remain valid telemetry peers.

## Capability negotiation

Hello adds `events` and one or more of:

- `event_chat`
- `event_server_chat` (server `/say`; independent of player identity)
- `event_player_join`
- `event_player_leave`
- `event_player_death`
- `event_player_advancement`

Only advertise a family whose hook is actually installed. Backend must inspect hello,
not infer event support from loader, MC version or bridge version. No new ACK fields,
subscription messages or event requests are required. Unknown additive capabilities
and frames must not invalidate an otherwise compatible protocol-1 session.

## Frames

```json
{"type":"event","event":"chat","timestamp":1730000000000,"player":{"uuid":"00000000-0000-0000-0000-000000000001","name":"Alex","dimension":"minecraft:overworld","x":1.0,"y":64.0,"z":2.0},"message":"hello"}
{"type":"event","event":"chat","source":"server","timestamp":1730000000000,"message":"Restart in ten minutes"}
{"type":"event","event":"player_join","timestamp":1730000000001,"player":{"uuid":"00000000-0000-0000-0000-000000000001","name":"Alex"}}
{"type":"event","event":"player_leave","timestamp":1730000000002,"player":{"uuid":"00000000-0000-0000-0000-000000000001","name":"Alex"}}
{"type":"event","event":"player_death","timestamp":1730000000003,"player":{"uuid":"00000000-0000-0000-0000-000000000001","name":"Alex"},"message":"Alex fell from a high place"}
{"type":"event","event":"player_advancement","timestamp":1730000000004,"player":{"uuid":"00000000-0000-0000-0000-000000000001","name":"Alex"},"advancement_id":"minecraft:story/mine_stone","title":"Stone Age","description":"Mine stone with your new pickaxe"}
```

Required envelope fields: `type:"event"`, `event` from the five labels above,
`timestamp` (Unix epoch milliseconds of observation), and, for player events, `player.uuid,name` strings.
Optional player context: `dimension` string and finite numeric `x,y,z`. Legacy Forge
uses its actual numeric dimension ID rendered as a string (`"0"`, `"-1"`, etc.); do not
pretend these are namespaced resource IDs.

- `chat`: required `message`. Player chat carries the real player identity. Only an
  observed public server `/say` broadcast has `source:"server"` and **no** `player`.
  Its text does not include the `[Server]` display prefix. Accept this variant only
  when both `event_chat` and `event_server_chat` were advertised; neither arbitrary console output nor a successful command
  response is a game message. Modern adapters emit it with `BridgeCore.emitServerChat`.
- `player_join`, `player_leave`: no additional required fields.
- `player_death`: required `message`, plain localized Minecraft death text.
- `player_advancement`: required namespaced `advancement_id`; optional plain `title`
  and `description`. Only completed, player-facing chat-announced advancements are
  forwarded, not recipe/background grants. There is no advancement support claim
  on Minecraft 1.7.10 (which predates advancements).

Fabric 0.1.17, NeoForge and legacy Forge suppress death events when `showDeathMessages` is false
and advancement events when `announceAdvancements` is false. Advancement display
metadata must also allow chat announcements. These hooks do not bypass broadcast
privacy choices merely because an external client is connected.

Optional `message_legacy`, `title_legacy`, and `description_legacy` contain safe
legacy section-sign formatting of the corresponding plain field. NeoForge exports
resolved inherited standard 16-color/bold/italic/underline/strikethrough styling;
custom RGB colors, click/hover/insertion actions and obfuscation are not exported.
Plain fields remain required fallbacks. Styled fields have the same 4096-unit
bounds and share the top-level truncation flag. Legacy Forge currently exports
plain fields only; do not infer styled fields from its event capabilities.

Strings are data, never HTML or executable command input. Identity fields are bounded
at 128 UTF-16 units; dimension/advancement ID at 256; message/title/description at
4096 each. Clipping does not split a surrogate pair and adds top-level
`truncated:true`; absence means no clipping. No frame `id`, `run_id`, sequence or
request/response correlation is added: the negotiated socket session already binds
the event to the backend instance/run. Consumers must reject unsupported/malformed
families rather than treating them as console output.

## Delivery and safety

Events are best-effort and live-only, never persisted by the mod. Before hello ACK,
during disconnection and after shutdown they are discarded. Each session owns a
separate 64-event bounded queue; overflow drops the new event, rather than dropping
command replies or invalidating the session. There is no replay, exactly-once,
durability or final-shutdown delivery guarantee. Consumers may mark disconnect gaps;
they must not fabricate missing events from telemetry/logs. Event producers perform
no socket I/O on the Minecraft thread; all player/world reads happen in server-side
hooks. Canceled chat/death events are ignored at LOWEST listener priority, but another
mod can still cancel later at the same priority. A death event is the loader's death
notification, not an absolute transactional guarantee that no later listener revives
the player.

## Loader implementer API

`ServerBridgeAdapter` / `LegacyServerAdapter` adds default
`String[] eventCapabilities()` (empty for old adapters). Return only `event_*`
capabilities, not `events`; the core adds that umbrella capability.

`BridgeCore` / `LegacyBridgeCore` adds:

```java
public void emitEvent(String event, JsonObject player, JsonObject details)
```

Pass the short family label (`"chat"`, not `"event_chat"`), an actor with `uuid,name`,
and null or event-specific details. Common `EventFrames` whitelists fields, checks
required values, caps text, and creates the envelope. Unknown families and those not
advertised by the adapter are discarded. Input objects are not retained or mutated.

## Scope

Reference reviewed: MineAstr `minecraft-mod/src/main/java/com/mineastr/MineAstr.java`,
particularly server chat, login/logout, LOWEST uncanceled player death and advancement
callbacks. This implementation does not import MineAstr networking, auth, agent state,
client-side features, block-learning or navigation hooks.

Version 0.1.14 is a new artifact release; never overwrite old 0.1.12/0.1.13 artifacts or
receipts. Existing advertised MC/loader compatibility ranges are not broadened merely
because event code compiles. Runtime coverage and any incomplete loader integration
must be reported separately from build success.
