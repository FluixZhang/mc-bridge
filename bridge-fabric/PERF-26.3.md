# 26.3: limited paired native-chat cost check

Compared the immutable **0.1.15 baseline** (no chat hook without Fabric API)
against **0.1.16** (native public chat). Both servers had **only the bridge**
installed. The comparison includes frame construction and IPC delivery, not
just the injected method call. This is a low-load sanity check on one shared
host, not a production capacity test.

## Controls and workload

- Minecraft 26.3, Fabric Loader 0.20.1, Temurin 25.0.5+8 x86-64,
  `-XX:ActiveProcessorCount=2 -Xms256m -Xmx1200m`, same launch JAR, libraries,
  server properties and private loopback port. Each JVM started from a fresh
  byte-identical copy of one existing **test** world's save (including chunks
  and player data; only `session.lock` excluded). Each returned the same `/seed`.
- Four fresh JVMs, **one at a time**, in A–B–B–A order. Two reversed-order pairs
  reduce simple first/last bias; no CPU pinning or exclusive host reservation.
  `ActiveProcessorCount` is a JVM sizing hint, not a CPU quota.
- The same offline player spawned at the same coordinates each time, remained
  connected and stationary, responded to chunk/keep-alive traffic, and had
  operator permissions to avoid the chat rate limiter. View/simulation distance
  2. No console commands during measurement.
- First wait for occupied telemetry, then ≥10 s warmup, then ~16 s idle with
  player connected, then ~16 s chat. In the chat phase 32 fixed public messages
  were scheduled 500 ms apart. All 32 were echoed over the game protocol on each
  run. Baseline emitted zero chat IPC events; candidate emitted all 32 in order.
- As in [the functional audit](AUDIT-NATIVE.md), one temporary, network-disabled
  Compose test container, read-only test inputs, private writable scratch, no
  host ports or live instances. This run did not rebuild either JAR.

## Metric

Bridge telemetry was requested every 1,000 ms. **Individual tick timings were
not collected.** `mspt` in each report is the mean duration of ticks in its
preceding (up to 60 s) history. Adjacent rolling means cannot be interpreted
as independent tick observations. For each phase the harness selects boundaries
at the first telemetry sample at/past 0, 4, 8, 12 and 16 s. All boundaries are
before 58 s of tick history, before any 60 s eviction. With `n = sample_ticks`
and `m = reported mspt`, each disjoint window's mean tick duration is:

```
(n_end × m_end − n_start × m_start) / (n_end − n_start)
```

Phase means below are weighted by the actual tick counts. TPS uses tick-count
deltas and elapsed report timestamps, so rounding/scheduling can give small
excursions above 20. The resulting window means reveal neither individual-tick
p95 nor worst tick. The raw report includes the original snapshots and selected
window endpoints, not just derived results.

## Results (2026-11-19)

| Trial | JVM / scenario UTC, start–stop¹ | Build | Host load, start→end² | Idle: ticks / mean MSPT | Chat: ticks / mean MSPT |
| ---: | --- | --- | ---: | ---: | ---: |
| 1 | 08:32:44–08:33:45 | 0.1.15 | 2.90→2.21 | 332 / 5.149 ms | 330 / 3.342 ms |
| 2 | 08:33:45–08:34:45 | 0.1.16 | 2.21→2.99 | 327 / 4.619 ms | 326 / 4.499 ms |
| 3 | 08:34:45–08:35:45 | 0.1.16 | 2.99→1.97 | 331 / 4.803 ms | 329 / 4.970 ms |
| 4 | 08:35:45–08:36:46 | 0.1.15 | 1.97→1.74 | 332 / 5.325 ms | 329 / 3.542 ms |

¹ Scenario start just before JVM spawn, through clean exit; includes startup/warmup, not just data windows.
² Linux 1-minute host load average, not JVM utilization.

Pooled across the two trials per build, baseline → candidate tick-weighted mean:
**idle 5.237 → 4.711 ms/tick**, **chat 3.442 → 4.736 ms/tick** (chat delta +1.294 ms/tick). The two pairwise candidate-minus-baseline chat deltas were **+1.157** and **+1.428 ms/tick**. Phase throughput ranged from 20.00 to 20.04 TPS; no sustained TPS loss was visible at this workload.

Each measurement phase lasted 16.30–16.60 s. The largest measured sender schedule deviation from the 500 ms cadence was 1.9 ms. Server command result: `Seed: [-5713442313804005253]`. World-tree SHA-256: `61db2663932897e2b9b2a9142d60329d2f285818fc10ef9d48eae0a6d2ff6d84`.

The idle phase always came first, so JIT warmup, chunk/entity work and cache state can make later chat phases **cheaper** than idle even with extra work. Two pairs on a shared, unpinned host cannot isolate per-message cost or establish equivalence. Do not extrapolate to large player counts, modpacks, long-run GC or tick-latency tails.

[Raw telemetry, schedules, seeds, input hashes and per-window results](tests/evidence/016-26.3-perf.json).

## Repeat

Use the same private container and read-only launcher/server/libraries/JDK
mounts described in [AUDIT-NATIVE.md](AUDIT-NATIVE.md). Also mount an already
stopped **test-world snapshot** at `/in/world`, both JARs, and an empty writable
scratch volume. Use one container/JVM sequence without other benchmark jobs:

```sh
TMPDIR=/scratch python3 /probe/chat_perf.py \
  --java /jdk/bin/java --server /in/server.jar --launcher /in/loader.jar \
  --libraries /in/lib --world /in/world --eula /in/eula.txt \
  --baseline /in/old.jar --candidate /in/new.jar --output /scratch/new-perf.json
```

Do not use managed instance directories. The harness clones its inputs per
trial and checks the hello, occupied player telemetry, game echoes and expected
IPC chat counts so measurement cannot pass by silently dropping the workload.
