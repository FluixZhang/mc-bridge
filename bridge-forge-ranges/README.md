# Forge closed loader ranges (bridge 0.1.20, protocol 1)

One JAR per **exact Minecraft release**, not one JAR per Forge major. The range
is a compatibility inference between tested endpoints; it is not a claim that
every intervening loader or modpack was run. The old exact artifacts, evidence
and build gates are unchanged. Nothing here deploys or imports a JAR.

| Minecraft | Java | Inclusive Forge range | Published coordinates inspected | Final JAR gameplay samples |
|---|---:|---|---:|---|
| 1.20.1 | 17 | 47.3.0–47.4.28 | 56 | both ends and 47.4.0 |
| 1.20.3 | 17 | 49.0.1–49.0.2 | 2 | both ends (entire line) |
| 1.20.4 | 17 | 49.0.3–49.2.13 | 79 | both ends |
| 26.1 | 25 | 62.0.0–62.0.9 | 8 | both ends |
| 26.1.1 | 25 | 63.0.0–63.0.2 | 3 | both ends |
| 26.1.2 | 25 | 64.0.0–64.1.6 | 24 | both ends |
| 26.2 | 25 | 65.0.0–65.1.6 | 17 | both ends |
| 26.3 | 25 | 66.0.0–66.1.9 | 20 | both ends |

Four further Java 21 rows (1.20.6, 1.21.1, 1.21.8, 1.21.11), their own ABI
analysis and eight player probes are documented in [NAMED.md](NAMED.md).

## New candidate descriptor (0.1.21)

`build.py MC --candidate` now admits later patches of the highest reviewed
Forge minor in `mods.toml`, without changing the release selector. The 49.0.2
MC split remains closed. Existing endpoint digests and reports authorize only
0.1.20. Candidates are written to `build/0.1.21/<mc>/libs/` without a
manifest; building one leaves the historical release directory untouched.
Run the following commands with `--historical` to reproduce the reviewed bytes.

## Rebuild and verify (0.1.20)

From `mc-bridge`, use Python 3.11+. First reproduce the ledger-pinned 0.1.19
inputs using the original [ForgeGradle](../bridge-forge-1.20.1/README.md),
[SRG](../bridge-forge-srg/README.md), [named](../bridge-forge-modern/README.md)
or [26.x](../bridge-forge-26-runtime/README.md) recipe. For 1.20.1 the input
is 47.3.0; for the other SRG lines it is the upper endpoint. For named and
26.x, **both** exact endpoints are required. Their executable and resource
entries must be identical after normalizing the two version descriptors.

```sh
python3 bridge-forge-ranges/build.py 1.20.1 --historical --candidate   # no importable manifest
python3 bridge-forge-ranges/build.py 1.20.1 --historical               # admit reviewed final bytes
# Build all reviewed rows (requires all the original exact inputs).
for mc in $(python3 -c "import json; print(*(list(json.load(open('bridge-forge-ranges/matrix.json'))) + list(json.load(open('bridge-forge-ranges/named.json')))))"); do
  python3 bridge-forge-ranges/build.py "$mc" --historical || exit 1
done
python3 -m unittest discover -s bridge-forge-ranges
```

Collect `bridge-forge-ranges/build/<mc>/libs/manifest.json` **only after a
successful release build**. A candidate or failed release clears this metadata.
The packager does not edit bytecode or reuse an old JAR digest. It rewrites the
Forge dependency and bridge version in `META-INF/mods.toml` and the implementation
version in `META-INF/MANIFEST.MF`. It hashes the final deterministic JAR, checks
its [digest and runtime evidence](verified.json) and emits the corresponding
closed backend selector, e.g. `>=47.3.0 <=47.4.28`. Minecraft stays `[1.20.1]`.

## What was verified

* [Exact runtime reports](evidence/gameplay) include the actual hello, installed
  JAR digest, gameplay events and clean process exit. Runs used dedicated,
  disposable worlds in the network-isolated `mcs-operation-tests` Compose
  service, with only the candidate mod. 47.4.28 used the **actual Project
  Infinity installation's libraries** read-only. No instance mods, world,
  configuration or socket were used. The 47.3.0, 47.4.0 and 47.4.28 patched
  server hashes are recorded separately in `verified.json`.
* Java 17 endpoints passed the existing `bridge-forge-modern/tests/live.py
  --players` suite: IPC, command/completion, dimension telemetry, player and
  server chat, joins/leaves, advancements, deaths and suppression checks. The
  separate [47.4.28 parity report](../tests/parity-evidence-ranges/forge-1.20.1.json)
  checks shared command/telemetry behavior without a player. Java 25 endpoints
  used `bridge-forge-26-runtime/tests/live.py`, including a second parity session
  with a real protocol player. Both probes accept `--candidate MC FORGE BRIDGE`
  to test without producing release metadata; the actual hello must match.
* [Offline API results](evidence/api.json) enumerate all **209** numeric Forge
  coordinates in the table above from the official Forge Maven metadata snapshot
  (SHA-256 `9ae7c07cfb7c32d2a87d6eb089b1231eedd68c7dc1ee1157732b5144c6e74f6a`).
  The subscribed Forge event classes and relevant Forge superclasses are
  byte-identical within each line, except on 1.20.4 where two tick classes
  changed **without changing their public signatures**. On bus 6 the checker
  also tests the `MinecraftForge.EVENT_BUS` field. On 26.x it checks the
  universal and eventbus JARs against the exact shim list and resolves
  `EventBus.addListener(Consumer)` including its return descriptor. This does
  **not** establish intermediate patched-game method bodies, mixin call sites,
  third-party interactions or every loader API; actual runtime samples matter.

To repeat the static audit, put the official numeric coordinates' `universal`
JARs in a flat cache, plus the 26.x `shim` JARs and their declared `eventbus`
JARs. Keep their Maven filenames. With `javap` on PATH:

```sh
python3 bridge-forge-ranges/audit_api.py maven-metadata.xml /path/to/cache > /tmp/api.json
diff bridge-forge-ranges/evidence/api.json /tmp/api.json
```

## Deliberate exclusions

* **Legacy**: keep 1.7.10 `10.13.0.1150–10.13.4.1614` and 1.12.2
  `14.23.5.2768–14.23.5.2864` as previously verified. No new Java 8 scanner,
  transport or early-14.23.x runtime evidence was obtained.
* **SRG**: 1.20 stays at 46.0.14 and 1.20.2 at 48.1.0. Attempts to prepare
  the opposite endpoints (46.0.1, 48.0.0) stopped at Mojang mapping resolution
  in the offline installer, **not** at a bridge ABI failure. Only the old exact
  releases are selectable. On 1.20.1 there is no claim below 47.3.0 or after
  47.4.28. Forge 49 spans two different MC releases; never join their ranges.
* **Java 21**: 1.21/51.0.33, 1.21.3/53.1.16, 1.21.4/54.1.22,
  1.21.5/55.1.18, 1.21.6/56.0.9, 1.21.7/57.0.3 and 1.21.10/60.1.18
  have single accepted pins, not same-MC endpoint evidence. On 1.21.9 keep
  only 59.0.4: 59.0.5 failed clean shutdown, even in the no-mod control.
  No matching numeric releases were present for 1.20.5 or 1.21.2.
* No cross-Minecraft selection, snapshot/qualifier inference, unsupported
  historical MC adapter or open-ended future Forge build is introduced.
