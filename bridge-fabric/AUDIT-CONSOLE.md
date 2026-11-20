# Fabric 0.1.18 — console `/say` and advancement display text

Release JAR: `mc-bridge-fabric-1.20plus-0.1.18.jar`, SHA-256
`bbecd1126677bd6ab6720592194f0c2d66a22b5c5e1e0f69e16dc2cb52c156ed`.
All the `018-*.json` reports in [tests/evidence](tests/evidence/) identify this JAR.

| Runtime tested with a real offline player | Fabric API |
| --- | --- |
| 1.20.1, 1.20.4, 1.20.6, 1.21.1, 1.21.11 | Absent |
| 26.1, 26.1.1, 26.1.2, 26.2, 26.3 | Absent |
| [26.3 with upstream and downstream veto co-mods](tests/evidence/018-26.3-api.json) | 0.166.2+26.3 |

Each server advertised both `event_chat` and `event_server_chat`. The tests
sent `say hello @a` to process stdin and a second, distinct `say … @a` through
the IPC command handler while one player was online. The client received the
expanded announcements. Each IPC event body contained the actual player name
(e.g. `hello McsAuditPlayer` on 26.x), not `@a`. Each appeared exactly once with
`source: "server"` and no `player`; an operator's `/say` separately produced one
frame with that player's UUID.
Chat and `/me` from a player remained player events. A self-whisper, console
`me` and console `tellraw` produced no chat frames. On 26.x the game client
also confirmed the actual public announcements, system message, and private
whisper/team message packets. None of this relies on echoed stdout or counting
command replies.

The 26.3 API run installed a second test-only mod that cancels at the **head
of the private delivery method**, after the command adapter has identified the
broadcast. Both physical `say veto-stdin` and IPC `say veto-ipc` were vetoed:
the real player received two distinct system acknowledgements, the IPC command
still reported success, but neither denied announcement nor acknowledgement
appeared as chat. Subsequent allowed selector announcements still appeared once.
The [negative control](tests/evidence/control-26.3-pre-tail-expected-failure.json)
ran exactly that test against the previous pre-tail build and failed as expected:
both denied announcements appeared as chat despite the veto acknowledgements.

The gameplay tests also checked a public completion of `minecraft:story/mine_stone`
carried the display title `Stone Age` and description `Mine Stone with your new Pickaxe`.
Partial criteria, recipes without a public display, and advancement announcements
disabled by gamerule yielded no advancement frames. Unsupported display accessors
are not a reason to send invented text or to loosen the public completion gate.

To repeat, use `:bridge-fabric:build`, then `tests/legacy_chat_audit.py --gameplay`
on the [intermediary fixture](AUDIT-LEGACY-CHAT.md) or `tests/runtime_audit.py
--player --gameplay` on the [26.x fixture](AUDIT-NATIVE.md), with the new JAR and
`--bridge-version 0.1.18`. The 26.3 API case also uses the [two veto fixtures](tests/moderation-fixture.md).
Use disposable test directories, not a production instance. Use the historical
source and probes for historical release reports.

`tests/advancement_death_shape.py` additionally checks the console broadcast and
source/type selectors and advancement display selectors against intermediary v2
mapping JARs for 1.20–1.20.6 and 1.21–1.21.11 (all releases). These symbol
checks are not gameplay tests, nor do they guarantee delivery with mods that
replace the vanilla broadcast.
