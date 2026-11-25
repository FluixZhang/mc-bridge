# Java 21 NAMED Forge ranges (bridge 0.1.20)

| Exact Minecraft | Forge bounds (inclusive) | Published coordinates checked for Forge API links | Live gameplay samples |
| --- | --- | ---: | --- |
| 1.20.6 | 50.1.0 – 50.2.15 | 56 | both endpoints |
| 1.21.1 | 52.0.0 – 52.1.20 | 69 | both endpoints |
| 1.21.8 | 58.0.0 – 58.1.26 | 35 | both endpoints |
| 1.21.11 | 61.0.0 – 61.2.4 | 33 | both endpoints |

These are **bounded ABI inferences**, not claims that every patch or modpack was booted. No claim for 50.0.x, another Minecraft line, an unbounded Forge major, or 59.0.5. The [existing exact-release gate](../bridge-forge-modern/README.md) and its quarantine are unchanged.

**Build.** Prepare the two digest-pinned 0.1.19 exact JARs as described by that gate (`:bridge-forge-runtime:jar -PforgeRuntime=…` with each checked NAMED installer shim). From `mc-bridge`, run:

```sh
python3 bridge-forge-ranges/build.py 1.21.8 --historical --candidate  # JAR only
python3 bridge-forge-ranges/build.py 1.21.8 --historical              # reviewed digest + both reports required
python3 -m unittest discover -s bridge-forge-ranges -p test_named.py
```

The packager uses the oldest accepted payload. Before packaging, it compares every non-directory entry in both exact inputs after normalizing only the version metadata in `MANIFEST.MF` and `mods.toml`. The JAR declares an exact Minecraft dependency and closed Forge bounds; its local `build/<mc>/libs/manifest.json` uses the matching inclusive loader selector. The final packaged bytes must match [named.json](named.json) and **both** [endpoint reports](evidence/named) before writing selection metadata. `--candidate` clears any prior manifest. Nothing here installs a mod, imports it into the backend or publishes it.

**Live evidence.** All eight runs used `bridge-forge-modern/tests/live.py /seed /work/<jar> /jdk21/bin/java --candidate <mc> <forge> 0.1.20 --players` in the offline `mcs-operation-tests` Compose `tests` service (image ID `406df87e862d`, OpenJDK 21.0.12.1). Only the test EULA, server libraries and exact shim populated the disposable server; the only mod was the candidate. Both real-server hellos per line matched the expected MC, Forge, bridge and protocol for the **same SHA-256**. Each run passed command, completion, dimension telemetry and player assertions, observed eight chat, four join, four leave, two public advancement and one public death events, and exited normally on `stop`. Gamerule, recipe, team-death and non-public chat exclusions were exercised. These were not production-instance or full-modpack tests.

**Static evidence.** [named-api.json](evidence/named-api.json) lists the 193 numeric Forge coordinates in the reviewed Maven metadata snapshot (`sha256:9ae7c07cfb7c32d2a87d6eb089b1231eedd68c7dc1ee1157732b5144c6e74f6a`). For each, `named_api.py` reads the candidate constant pool and verifies that its referenced `net.minecraftforge` classes and public members resolve (including inherited members) with the same descriptors, public/interface status and static/instance shape as at the oldest endpoint. Inputs are the published universal, eventbus, fmlcore, javafmllanguage and forgespi JARs, each checked against the SHA-256 in **that coordinate's** `bootstrap-shim.list`. This covers both event bus 6 and 7, including intermediate bus 7 betas. It does not test runtime behavior or every patched Minecraft method between endpoints.

To reproduce for one line, put the official shims and declared JARs in a flat cache (original filenames), then run offline:

```sh
python3 bridge-forge-ranges/named_api.py bridge-forge-ranges/build/1.21.8/libs/*-0.1.20.jar \
  58.0.0 58.1.26 maven-metadata.xml /path/to/cache
```
