# SRG candidate recovery and promotion

## Actual evidence recovered

The prior agent's fixtures had **not** been cleaned. The completed commands in `/tmp/srg-final-probes.sh` produced these reports:

| Exact MC / Forge tuple | Existing fixture | Parity exit / passed | Player exit / players |
|---|---|---|---|
| 1.20 / 46.0.14 | `/tmp/mcs-srg-1.20-46.0.14` | 0 / true | 0 / true |
| 1.20.2 / 48.1.0 | `/tmp/mcs-srg48-test` | 0 / true | 0 / true |
| 1.20.3 / 49.0.2 | `/tmp/mcs-srg-1.20.3-49.0.2` | 0 / true | 0 / true |

For each fixture, the recovery audit checked `parity.exit`, `players.exit`, both reports' `exit_code` and `sha256`, and exact hello identity: protocol 1, loader `forge`, the tuple above, bridge `0.1.19`. It also checked that the full-player reports contain chat, join, leave, advancement and death events. Existing 1.20 and 1.20.2 archived player reports matched their fixture reports as parsed JSON.

The full parity transcripts are preserved byte-for-byte under `parity/<pair>.json`. The 1.20.3 full-player report is preserved byte-for-byte as `1.20.3-49.0.2.json`; the other two player reports were already archived. `../verified.json` previously authorized 1.20 and 1.20.2; this recovery added only the missing 1.20.3 digest after checking the completed evidence.

These are **recovered completed live results**, not newly executed live probes. The shared parity runs used no player client (`player_test: false`, `co_mods: {}`). The separate Forge `--players` runs supply player/chat/gameplay evidence. This does not establish parity telemetry sampling with a connected player or compatibility with third-party mods.

## Reproducible builds actually repeated

All three candidates were rebuilt offline against the existing fixtures using the current `build-installed.py`. Every rebuilt candidate reproduced its previously tested digest:

| Pair | JAR bytes | SHA-256 |
|---|---:|---|
| 1.20-46.0.14 | 35340 | `de0ca01b1dcb01e732b757c59745f900aa8bd8d1a8d39bb4e0eabea1bf68ec15` |
| 1.20.2-48.1.0 | 35494 | `cae9b295be27365a217a7325419582cf2bde424461e1cddcc0922d1a61590339` |
| 1.20.3-49.0.2 | 35473 | `a4c840ccaeda249accd7d70acd6492beb1c4f505c44414f36e57e4bc618c073a` |

Executed from the parent repository:

```sh
for pair in 1.20-46.0.14 1.20.2-48.1.0 1.20.3-49.0.2; do
  base=/tmp/mcs-srg-$pair
  if [ "$pair" = 1.20.2-48.1.0 ]; then base=/tmp/mcs-srg48-test; fi
  python3 mc-bridge/bridge-forge-srg/build-installed.py "$pair" "$base" \
    /usr/lib/jvm/java-17-openjdk-amd64 \
    /tmp/mcs-srg48-test/libraries/net/minecraftforge/ForgeAutoRenamingTool/1.0.5/ForgeAutoRenamingTool-1.0.5-all.jar \
    /tmp/forge49-runtime/libraries/net/minecraftforge/srgutils/0.5.6/srgutils-0.5.6.jar \
    --installer "$base/installer.jar" >"/tmp/srg-recovery-$pair-build.log" 2>&1 || exit
done
python3 mc-bridge/bridge-forge-srg/release.py 1.20.3-49.0.2
```

All commands exited successfully. The initial 1.20.3 rebuild correctly remained candidate-only until its evidence and digest were added; the explicit release command then produced its canonical `build/1.20.3-49.0.2/libs/{JAR,manifest.json}`. Builder inputs are checksum-checked by the existing builder. This repeat establishes reproducibility on the available JDK 17/fixture environment, not across all JDK vendors or versions.

## Canonical manifests validated

The already-built backend `bridge_matrix` example was executed, without rebuilding or touching a production artifact store:

```sh
mcs-backend/target/debug/examples/bridge_matrix \
  mc-bridge/bridge-forge-srg/tests/selection-catalog.json --require-each \
  --parity-dir mc-bridge/bridge-forge-srg/evidence/parity \
  mc-bridge/bridge-forge-srg/build/*/libs/manifest.json \
  > mc-bridge/bridge-forge-srg/evidence/selection.json
```

Exit status was 0. The report contains four imported/selectable canonical releases (including the preexisting 1.20.4 / 49.2.13) and three archived parity runs matched to the selected release digests. The backend example imports into a temporary CAS. An additional read-only consistency check confirmed:

- exactly four manifests, all at `build/<pair>/libs/manifest.json`;
- manifest sizes and digests match their JARs and `verified.json`;
- candidate and released JAR bytes are equal;
- all four archived player reports have `players: true`, exit 0 and matching digests;
- every field of the three parity summaries agrees with the complete archived transcript.

## Safety and remaining limitations

No servers were launched during this recovery. No seeds, production instances, EULAs, backend code or sibling bridge modules were modified; nothing was deployed or committed. The original disposable probes reused `/tmp/forge49-runtime/eula.txt` (already `eula=true`) and used `NODE_PATH=/data/srv/mcs-operation-tests/test-data/fabric017/client/node_modules`. That client dependency directory was not changed. The maintained `../tests/verify.py` wrapper remains the documented way to repeat isolated probes; it was not rerun in this recovery.

The recovered 1.20.3 server log contains a flat-world `No key layers in MapLike[{}]` message and a Yggdrasil public-key request timeout. These are not hidden: the offline player probe nevertheless completed, saved all dimensions, and exited 0. Online authentication and external service availability are not proven by this evidence. The alternative ForgeGradle development recipe remains unverified and is not authorized as a release source. No remaining defect was found in the three exact tested SRG artifacts; no adjacent Forge versions are authorized by these results.
