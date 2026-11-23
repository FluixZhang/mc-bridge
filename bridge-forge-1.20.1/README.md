# Forge 1.20.1 / 47.3.0

This is the SRG/Java 17 build of the [modern Forge bridge](../bridge-forge-modern/README.md).
From the `mc-bridge` root, build with `./gradlew --configure-on-demand :bridge-forge-1.20.1:build`.
ForgeGradle 6.0.36 reobfuscates the mod before `releaseManifest` hashes it. Use the
JAR named by `build/libs/manifest.json`. Exact bounds only; this does **not** register
other Forge 47 versions. The old 0.1.14 artifact is not replaced.

For the separately packaged 0.1.20 closed Forge range, see the [range build and endpoint evidence](../bridge-forge-ranges/README.md).
