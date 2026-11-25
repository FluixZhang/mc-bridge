# Building the 0.3.1 wildcard runtime JARs

The 50 server-side mods retain their 3 Fabric Java profiles, 24 Forge adapters and 23 NeoForge adapters. The **build targets** are still pinned. The loader **dependency version checks** are unrestricted. These JARs are candidates for isolated verification, not a claim that an adapter runs on every Minecraft, Java or loader version. A missing entrypoint, required mixin, ABI, bytecode level or fork identity check still fails normally.

| Runtime format | 0.3.1 admission declaration |
| --- | --- |
| Fabric `fabric.mod.json` | `minecraft`, `fabricloader`, `java`: `"*"`. Server entrypoint and mixins retained. |
| Forge / NeoForge TOML (including both files on transitional versions) | `loaderVersion="(,1),[1,)"` and `versionRange="(,1),[1,)"` for both required loader-family and Minecraft dependencies. The two disjoint ranges cover both sides of 1, including 1. Do not substitute `(,)`: Maven 3.8.5 rejects it. |
| Legacy Forge 1.7.10 / 1.12.2 | `@Mod.acceptedMinecraftVersions="(,1),[1,)"`: every version below 1 **or** every version at or above 1. Both legacy FML parsers reject `(,)` as “identical boundaries”; leaving the annotation empty would fall back to the loader's own game range. Omit informational `mcversion` in `mcmod.info`. Keep `acceptableRemoteVersions="*"`. |

Mod ID `mcs_bridge`, release identity `0.3.1`, lifecycle entrypoints and IPC protocol 1 remain intact. `MCS-Build-Profile` (Forge-family) or `MCS-Target-Java` (Fabric) identifies the build without restricting runtime admission.

## Rebuild

Run `release/build-0.3.1.py` from this repository with Python 3.11+, the included Gradle wrapper on Java 21, installed JDK 17 and 21 toolchains and `JAVA25_HOME` pointing at a JDK 25. Use a clean build checkout. The fixed NeoGradle / ForgeGradle modules require their pinned development dependencies or a prepared Gradle cache. Set Gradle options for your build host as usual. No server or installer is launched by the script.

Prepare trusted, **complete** installed dedicated server inputs on the build filesystem, not modpack directories to modify. Example `/build/inputs.json` (all paths absolute):

```json
{
  "runtime_root": "/build/bridge-inputs",
  "jdk17": "/usr/lib/jvm/java-17-openjdk-amd64",
  "renamer": "/build/tools/ForgeAutoRenamingTool-1.0.5-all.jar",
  "srgutils": "/build/tools/srgutils-0.5.6.jar"
}
```

* Under `runtime_root/forge/<mc>-<pin>/`, prepare the exact installations in [forge-0.3.1.json](forge-0.3.1.json), except 1.20.1 (ForgeGradle). For 1.20 and 1.20.2 also retain the original `installer.jar` in the directory. For SRG games the direct builder checks the mapping/tool inputs, composes the mappings and remaps the freshly compiled bridge. The Forge 1.20.1 and NeoForge fork tasks run **reobfJar**, not just `jar`.
* Under `runtime_root/neoforge/<pin>/`, prepare the installations in [neo-runtime-0.3.1.json](neo-runtime-0.3.1.json), plus `26.1.0.19-beta` and `26.1.1.15-beta` for the fixed 26.1 and 26.1.1 modules. The 1.20.2 / 1.20.4 / 1.20.6 / 1.21.1 modules use NeoGradle rather than that input tree. Exact classpaths, game pins, FML generations, accessors and required mixins remain per adapter. An incomplete installation is a build failure. In particular we did **not** widen down to NeoForge 21.3.56, 21.4.121 or 21.5.74: their installed argument files referenced a missing `server-…-extra.jar`.

```sh
mkdir -p build/release-0.3.1
python3 release/build-0.3.1.py --inputs /build/inputs.json build/release-0.3.1/artifacts-wildcard-r2
(cd build/release-0.3.1/artifacts-wildcard-r2 && sha256sum -c SHA256SUMS)
```

To collect explicit module outputs **without compiling**, omit `--inputs`. The collector requires a new directory, checks all final descriptors, identity, duplicate hashes and packaged classes, and writes `SHA256SUMS`. Opt-in build flags: `-PbridgeRelease031` (Gradle), `--release031` (direct SRG builder). No server, installer or running instance is touched by collection. Fabric `build-profile.json` reports are diagnostic, not installer manifests. Use only the parent repository's `tools/stage-bridge-wildcard.py` with the exact reviewed SHA-256 pin to populate its private verification store.

## Validation

`bridge-fabric:check` exercises the real Fabric version predicate on the packaged profiles. `RangeParserProbe.java` tests membership for low, high, boundary and qualified versions, with an exact-range negative control. Run it on the **actual loader's** version parser classpath; these parsers are not interchangeable:

```sh
# Legacy: use the built JAR's acceptedMinecraftVersions (javap -v on its @Mod entrypoint).
java -cp "$FORGE_1710:$GUAVA" release/RangeParserProbe.java cpw.mods.fml.common.versioning '(,1),[1,)'
java -cp "$FORGE_1122:$GUAVA" release/RangeParserProbe.java net.minecraftforge.fml.common.versioning '(,1),[1,)'
# Modern: Maven Artifact and its Commons Lang library from the installed server.
java -cp "$MAVEN_ARTIFACT:$COMMONS_LANG3" release/RangeParserProbe.java org.apache.maven.artifact.versioning '(,1),[1,)'
```

The release was rebuilt **before publication**. R1 (`ff8ae049…`) is rejected, not an alternate input: NeoForge 20.6.144 / FML 3.0.45's Maven Artifact 3.8.5 rejects `(,)` as identical boundaries before bridge hello, even if the JVM exits zero. Keep the existing 0.3.1 mod identity; never rebind a published artifact ID or reuse R1 trial evidence for changed bytes.

**R2 build pin:** SHA-256 of `build/release-0.3.1/artifacts-wildcard-r2/SHA256SUMS` is `37f4a0468923396a23fe3e4e947a6b2790a5e00a5b22d25245ba36d2eca5cb98`. The collector checked 50 distinct final JARs. `release/check-r2-delta.py <rejected-directory> <replacement-directory>` verified 45 changed JARs: all 50 TOMLs changed in exactly three predicates each; every class and other payload matched. The 3 Fabric and 2 legacy JARs are byte-identical. The new private stage assigns distinct `-wildcard-r2` IDs to all 45 replacements.

The union passed FML 10.13.2.1291, 10.13.4.1614 and 14.23.5.2860; Maven Artifact 3.8.5, 3.8.8, 3.9.1, 3.9.9, 3.9.16 and 3.10.0. These are range-parser tests, not server compatibility claims.

| Final-byte isolated server | Minecraft | Loader version | Verification |
| --- | --- | --- | --- |
| NeoForge | 1.20.6 | 20.6.144 | Bridge hello, IPC parity, clean stop |
| Forge | 1.20.6 | 50.1.0 | Bridge hello, IPC parity, clean stop |
| NeoForge | 26.1 | 26.1.0.19-beta | IPC and offline-player parity, clean stop |
| Forge | 26.2 | 65.0.0 | IPC and offline-player parity, clean stop |

Final-byte reports are under `build/release-0.3.1/r2-tests/`. The player runs checked join/leave, advancement, death, public chat, occupied telemetry and private-chat exclusion. The 1.20.6 build-side runs did not simulate a player. Staging and authoritative tuple trials are separate verification steps; this build does not authorize a production install.
