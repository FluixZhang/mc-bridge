# Fabric 0.1.16 native chat — 26.x player audit

Tested `mc-bridge-fabric-1.20plus-0.1.16.jar` (39,606 bytes, SHA-256
`a42b09f7d9ee2d6230f20b746be1a1c3b8bd8b6636f782f8bef00651449756c9`) with
Fabric Loader **0.20.1** and **Temurin 25.0.5+8**. These are real dedicated
servers and game-protocol player connections, not Java event invocations or
simulated backend chat. Neither the bridge nor client requires Fabric API.

| Minecraft | Protocol | Server mods in addition to bridge | Result |
| --- | ---: | --- | --- |
| 26.1 | 775 | none | PASS |
| 26.1.1 | 775 | none | PASS |
| 26.1.2 | 775 | none | PASS |
| 26.1.2 | 775 | Fabric API 0.155.2+26.1.2 | PASS |
| 26.2 | 776 | none | PASS |
| 26.3 | 777 | none | PASS |
| 26.3 | 777 | Fabric API 0.166.2+26.3 and [audit filter](tests/moderation-fixture.md) | PASS |

Raw IPC frames, fixture hashes, game echo packet IDs and process exit codes:
[`tests/evidence/016-26*.json`](tests/evidence). The `workdir` paths inside
those files are container paths; `/scratch` on the test host was the designated
`/data/srv/mcs/data/verification/native-chat` scratch directory.

## What passed

- Hello advertised `event_chat`, `events`, join/leave, telemetry, tick metrics,
  dimensions, players, commands and completions. TPS/MSPT and three dimensions
  were sampled. Successful `list`/`time set day`, rejected unknown command and
  `time set d` completion text/range were checked over actual IPC.
- Offline `McsAuditPlayer` joined and left a fresh world. Join and leave had its
  actual offline UUID; occupied and empty telemetry were observed.
- The client sent ordinary Unicode chat plus player `/me` and `/say`. Each was
  delivered back on the appropriate game packet and arrived **once**, in order,
  on IPC with the correct actor and original message. This is an observed result,
  not a transport exactly-once guarantee. No signed account or GUI client used.
- The client also received real private `/tell` and `/teammsg` messages and the
  console's `/say`. **None** produced a bridge chat event. The test set up a team
  and granted the disposable account operator permissions only in its own world.
- In the moderation case another mod vetoed `audit-denied` before broadcast; the
  player's client received its `audit-filter-blocked` system acknowledgement.
  Neither text appeared on IPC; ordinary chat immediately afterward still worked.
  The vetoing listener belongs only to this separate test mod, not the bridge.
- Every passing server stopped via its console and exited 0.

## Reproduction

Run inside a **one-shot, network-disabled test container** with no published
ports, no production mounts, an existing accepted *test* EULA, and a new writable
scratch directory on the data volume. For these runs the existing
`/data/srv/mcs-operation-tests` Compose service used `run --rm --no-deps tests`
with entrypoint unset, read-only root, scripts/JDK/JARs/libraries mounted
read-only, no capabilities, `no-new-privileges`, `TMPDIR=/scratch` and
`JAVA_TOOL_OPTIONS=-XX:ActiveProcessorCount=2`. Only scratch and temporary
container storage were writable. No players, worlds, configuration or launch
state were copied from a live instance. Minecraft only listened on loopback **in
that container**, and bridge IPC used a private Unix socket.

Example command **inside** this container (use matching pre-provisioned test
inputs; `/in/fabric-loader-server-…jar` is the generated installed launcher,
not an installer or generic bootstrap JAR):

```sh
TMPDIR=/scratch python3 /probe/runtime_audit.py \
  --java /jdk/bin/java --mc 26.3 --loader-version 0.20.1 \
  --server /in/server.jar --launcher /in/fabric-loader-server-0.20.1-minecraft-26.3.jar \
  --libraries /in/libraries --bridge /in/mc-bridge-fabric-1.20plus-0.1.16.jar \
  --eula /in/eula.txt --player --output /scratch/new-evidence.json
```

For the moderation run add `--api /in/fabric-api-0.166.2+26.3.jar
--moderation-mod /in/audit-filter.jar`. Use the [fixture recipe](tests/moderation-fixture.md).
The 26.2 test used the Mojang **bundler** `net/minecraft/server/26.2/server-26.2.jar`
from a verification cache, not a NeoForge-patched server. Test fixture setup
required a 26.3 whitelist entry and 26.3's additional teleport acknowledgement
coordinates; preliminary setup failures are not counted as bridge failures or passes.

This matrix does not establish compatibility with every mod, loader patch,
account-authenticated/signed client, or historical game version. Hardware
hostname and auth-service lookup warnings are expected with networking disabled;
we did not enable networking to suppress them.

A separate [paired 26.3 performance sanity check](PERF-26.3.md) compares
0.1.15 without chat capture to the same 0.1.16 JAR with native capture.
