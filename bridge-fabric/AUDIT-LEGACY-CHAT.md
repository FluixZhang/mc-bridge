# Native chat: older intermediary runtimes

The same `0.1.16` JAR as the [26.x audit](AUDIT-NATIVE.md), SHA-256 `a42b09f7d9ee2d6230f20b746be1a1c3b8bd8b6636f782f8bef00651449756c9`, passed on the following dedicated Fabric Loader 0.20.1 servers with no Fabric API or other mods:

| MC | JDK | Evidence |
| --- | --- | --- |
| 1.20.1 | 17 | [frames](tests/evidence/016-1.20.1-no-api.json) |
| 1.20.4 | 17 | [frames](tests/evidence/016-1.20.4-no-api.json) |
| 1.20.6 | 21 | [frames](tests/evidence/016-1.20.6-no-api.json) |
| 1.21.1 | 21 | [frames](tests/evidence/016-1.21.1-no-api.json) |
| 1.21.11 | 21 | [frames](tests/evidence/016-1.21.11-no-api.json) |

In each run, hello contained `event_chat`. A test player connected over the game protocol, sent two ordinary chat messages with a self-whisper and `/me` between them, confirmed receipt of the whisper in the game, and disconnected. Only the two public messages and the `/me` payload appeared as IPC chat; each had the right actor and appeared once. `list` returned successfully. These runs use offline identities, not a signed account, and do not test every patch version or every modpack.

## Repeat

Prepare a private test fixture with a Mojang `server.jar` and `loader/` containing the Fabric loader, matching intermediary mapping, Mixin, and ASM dependencies. Use a previously accepted **test** EULA. No server configuration, production worlds or credentials are used. Install the test-only Node client outside the repo and point `NODE_PATH` at its `node_modules`; neither it nor an npm dependency ships in the mod.

```sh
npm install --prefix "$TEST_CLIENT" --ignore-scripts --no-audit mineflayer@4.37.0
TMPDIR="$SCRATCH" NODE_PATH="$TEST_CLIENT/node_modules" \
python3 tests/legacy_chat_audit.py --fixture "$FIXTURE" --mc 1.20.1 \
  --java "$JAVA17/bin/java" --bridge build/libs/mc-bridge-fabric-1.20plus-0.1.16.jar \
  --eula "$TEST_EULA" --out "$SCRATCH/new-evidence.json"
```

The test creates a fresh workdir, loopback-only server and private IPC socket; the output JSON and sibling log are retained, while the disposable world is removed. For 26.x game protocol, use the separate harness linked above.
