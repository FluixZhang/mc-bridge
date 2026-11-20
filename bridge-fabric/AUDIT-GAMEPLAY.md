# Fabric 0.1.17 — public death and advancement events

The release JAR SHA-256 is `f39af3c055913a19ea25de6286a2e77f4685af7091fcef185c3adc8ad8511ca3`. The two new capabilities are independent: before hello, each probe checks for a call to its handler in the transformed game method and resolves its payload accessors. A version selector or installed Fabric API is not evidence that either hook works.

| Event | Vanilla observation point | What the frame contains |
| --- | --- | --- |
| `player_death` | The unrestricted system-message broadcast inside `ServerPlayer.die`, not its directed/team paths | Player and the actual plain death message |
| `player_advancement` | Immediately after the completion announcement in `PlayerAdvancements`: inline in older versions, in the display callback in holder-based versions | Player and namespaced advancement ID; no title/description is promised |

The hooks don't scan players' advancement trees or parse translated chat/log messages. If a mod replaces these broadcast paths, capture may be unavailable. The normal best-effort [protocol 1](../EVENTS.md) delivery rules still apply.

## Runtime coverage

Using Fabric Loader 0.20.1 and the same JAR, the following dedicated-server versions passed the gameplay checks without Fabric API: **1.20.1, 1.20.4, 1.20.6, 1.21.1, 1.21.11, 26.1, 26.1.1, 26.1.2, 26.2 and 26.3**. 26.1.2 and 26.3 also passed with matching Fabric API (the 26.3 run included the audit moderation mod). 1.20.6 and all seven 26.x runs additionally verified that a team member with `deathMessageVisibility never` did not generate a death frame while their public advancement was still forwarded.

For the remaining 1.20.x/1.21.x release versions (1.20, 1.20.2, 1.20.3, 1.20.5, 1.21 and 1.21.2–1.21.10), [the static audit](tests/advancement_death_shape.py) checked intermediary symbol descriptors. It also checked the two actual broadcast callsites in 1.20.2 server bytecode. Neither check is a live event-delivery test.

## Reproducing the gameplay check

Build with `./gradlew :bridge-fabric:build` in `mc-bridge`. With isolated, disposable server fixtures as in the [legacy audit](AUDIT-LEGACY-CHAT.md) and [26.x audit](AUDIT-NATIVE.md):

- For 1.20.x/1.21.x, point `tests/legacy_chat_audit.py` at the new JAR and pass `--gameplay` in addition to the fixture arguments.
- For 26.x, use `tests/runtime_audit.py` with `--bridge-version 0.1.17 --player --gameplay` and the matching launcher, libraries, JDK and server JAR. To test with Fabric API, also pass `--api <matching-fabric-api.jar>`.

The gameplay test connects actual offline-protocol players, changes the gamerules and runs `/advancement` and `/kill` through bridge IPC. It checks that a public completion and a public death each produce **one** frame with the expected identity and payload. With announcements disabled there must be none; a death-count scoreboard confirms a real death rather than just a successful command. A recipe grant and an individual criterion of an incomplete advancement must not produce public events even with announcements enabled.

See the `017-*.json` files in [tests/evidence](tests/evidence/) for individual handshakes, commands, event frames and run results. These are sampled runtime versions, not a guarantee about every patch or mod combination.
