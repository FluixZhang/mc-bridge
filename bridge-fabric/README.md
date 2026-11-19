# Fabric optional public chat — 0.1.15

0.1.15 fixes false command success when Brigadier rejects a command without invoking
its result callback. Success now requires an actual successful callback. This is a
new immutable artifact; 0.1.14 and its historical compatibility ranges are unchanged.
See [the 26.x / Java 25 runtime audit](AUDIT-26.md) for executed checks and limitations.

The bridge still compiles against Fabric Loader only and runs without Fabric API.
`fabric-message-api-v1` is a **suggested**, not required, runtime mod. No Fabric API
or Minecraft test classes are packaged in the release JAR.

When a compatible official `ServerMessageEvents.CHAT_MESSAGE` hook can be resolved
and registered, the bridge advertises `event_chat` in addition to its existing
presence capabilities. Registration happens before the initial hello. Reflection
supports Yarn, Mojang, and intermediary text getters; unsupported API shapes,
missing API, or linkage errors leave chat unadvertised. The bridge does not infer
API compatibility from the Minecraft version number.

The listener uses the post-allow public broadcast event and preserves the existing
`chat` wire shape with the actual callback player and original signed text where
available. It does not subscribe to `ALLOW_*`, private/per-recipient networking,
or `COMMAND_MESSAGE`. Official Fabric documentation specifies that player `/say`
and `/me` trigger both `COMMAND_MESSAGE` and `CHAT_MESSAGE`; subscribing only to the
latter avoids duplicates. No console command or log parsing is used.

## Intentionally unsupported

- Arbitrary public `GAME_MESSAGE`: its callback contains only server, component,
  and overlay flag, not the identity required by the existing chat wire.
- Advancement extraction from `GAME_MESSAGE`: localized announcement/display text
  is not a trustworthy namespaced advancement ID. No ID is guessed by matching
  titles, translating strings, or scanning logs.
- Player death, private messages, overlays, and unattributed console `/say`.

Consequently, no game-message, death, or advancement capability is advertised.
Public game-message support needs an explicitly agreed wire extension; advancement
support needs a trustworthy completion hook carrying the player and registry ID.
No such extension is made here.

## Verification

From the repository root:

```sh
.tools/gradle-8.8/bin/gradle -p mc-bridge --max-workers=2 :bridge-fabric:build
```

`check` runs two standalone Java 17 probes (no sockets, game server, world, or
production instance):

- `fabricMessageProbe`: uses **published Fabric API artifacts**, message API
  `6.0.6+78d798af4f` and API base `0.4.37+78d798af4f` (Minecraft 1.20.4 line).
  Minecraft types are small, explicitly marked test stand-ins. Assertions exercise
  the actual generic-erased `Event.register(Object)` and non-public
  `ArrayBackedEvent` implementation, actual typed callback dispatch, original text,
  documented player `/say` callback sequencing, no system/overlay forwarding,
  malformed messages, consumer failures, optional linkage failure, capabilities,
  and getter/profile reflection.
- `fabricNoApiProbe`: a separate JVM omits both Fabric API artifacts and checks
  that the real adapter loads, attempts registration safely, and remains
  presence-only.

These are isolated API-boundary tests, **not** evidence of live Minecraft mixin
execution, socket event delivery, private-command routing, or runtime coverage of
all Minecraft versions. `/say` and blocked-chat tests invoke the callback sequence
documented by Fabric rather than executing Minecraft commands. Existing version
ranges have not been broadened.

Release outputs remain `build/libs/mc-bridge-fabric-1.18plus-0.1.15.jar` and its
SHA-256/size `build/libs/manifest.json`. Building does not import or deploy them.
