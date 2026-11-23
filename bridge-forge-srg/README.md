# Forge 1.20 SRG — exact installed-server builds

`build-installed.py` is the canonical release builder. It does not install or launch Forge, download dependencies, write into a server, or touch an EULA. Use Python 3.9+, JDK 17, a complete trusted server install, `net.minecraftforge:ForgeAutoRenamingTool:1.0.5:all`, and `net.minecraftforge:srgutils:0.5.6`. Both tool JARs are checksum-pinned. The installer JAR is also required for the two classic layouts.

```sh
cd mc-bridge/bridge-forge-srg
python3 build-installed.py 1.20.2-48.1.0 /path/to/installed-server /path/to/jdk17 \
    /path/to/ForgeAutoRenamingTool-1.0.5-all.jar /path/to/srgutils-0.5.6.jar \
    --installer /path/to/forge-1.20.2-48.1.0-installer.jar
```

| MC / Forge | Installed binary build | Full player probe |
|---|---|---|
| 1.20 / 46.0.14 | passed | passed |
| 1.20.2 / 48.1.0 | passed | passed |
| 1.20.3 / 49.0.2 | passed | passed |
| 1.20.4 / 49.2.13 | passed | passed |

For 46/48, the installer emits a partial patched JAR; the builder overlays its classes on the checksummed base SRG server. For 49, it uses the complete patched server and the shim-declared runtime libraries. It checks the pair's original and merged mappings, composes the official-to-SRG mapping via obfuscated class names and descriptors, compiles the shared modern Forge bridge against a temporarily remapped **patched** server, and reobfuscates only the mod. No Minecraft or loader classes or mappings are redistributed. A successful compile alone is not a support claim.

The direct builder always writes `build/<pair>/candidate/<jar>`. The **only release output** is `build/<pair>/libs/{<jar>,manifest.json}`, written only if the final JAR's SHA-256 matches that pair in `verified.json`. No adjacent release, differently built JAR or untested digest is authorized. To test new bytes, use `bridge-forge-modern/tests/live.py` with `--candidate MC FORGE BRIDGE --players` on an isolated installation with an already accepted test EULA. Record exact successful hello, digest and clean shutdown before updating the gate.

`./gradlew --configure-on-demand --max-workers=1 -PforgeSrgMc=1.20.2 :bridge-forge-srg:build` from `mc-bridge` selects an alternative **development-only** ForgeGradle userdev recipe. Its output is isolated in `build/<pair>/forgegradle-candidate/`; releaseManifest is disabled. The userdev build was not independently verified (offline configuration timed out); it must not supply bytes to the release matrix.

To reproduce the parity and full-player probes for any listed pair with a preaccepted **test** EULA and Mineflayer installed for the test clients:

```sh
NODE_PATH=/path/to/test/node_modules python3 tests/verify.py 1.20.2-48.1.0 \
  --seed /path/to/installed-server --eula /path/to/preaccepted-test-eula.txt \
  --java /path/to/jdk17/bin/java --output /tmp/test-reports
```

The wrapper runs the shared parity and Forge player probes serially. For the 49.0.2 installer (runnable shim, no Unix argfile), it writes the `-jar <exact-shim>` launch arguments only in a disposable copy. It does not change the supplied installation or accept an EULA.


## Recorded evidence

`evidence/<pair>.json` contains the full-player probe results. `evidence/parity/<pair>.json` preserves the complete parity transcripts for 1.20, 1.20.2 and 1.20.3; `evidence/parity.json` is only their summary. Parity was run without `--player`; player events and chat-policy checks are covered by the separate `--players` probe, not by that summary.

The recovery audit reused successful `/tmp/srg-final-probes.sh` outputs from the existing disposable fixtures, checked both probes' recorded process exits, exact hello tuples and SHA-256 values, and rebuilt all three candidates offline with `build-installed.py`. All three rebuilds reproduced the tested digests. It did not relaunch the servers or accept a new EULA. See `evidence/RECOVERY.md` for provenance, commands and limitations.

Canonical backend manifest/import/selection validation can be repeated from the parent repository with the already-built offline example (no production store is used):

```sh
mcs-backend/target/debug/examples/bridge_matrix \
  mc-bridge/bridge-forge-srg/tests/selection-catalog.json --require-each \
  --parity-dir mc-bridge/bridge-forge-srg/evidence/parity \
  mc-bridge/bridge-forge-srg/build/*/libs/manifest.json
```

`evidence/selection.json` records that validation, including the three parity-to-selected-digest matches. This catalog covers only the four exact supported Forge tuples; it does not claim adjacent-version coverage.

See the [separate 0.1.20 closed ranges](../bridge-forge-ranges/README.md) for 1.20.3 and 1.20.4. The exact SRG build and its verified hashes above remain unchanged.
