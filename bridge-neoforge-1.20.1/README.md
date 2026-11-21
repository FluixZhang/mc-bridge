# Minecraft 1.20.1 — NeoForge's `net.neoforged:forge` fork

**Only NeoForge 47.1.106** is verified. This is a separate Java 17, protocol 1
release; do not register it as Forge or as all 47.x. The official distribution
is `net.neoforged:forge:1.20.1-47.1.106`. Its internal mod id and packages are
still `forge` and `net.minecraftforge`, but its own `mods.toml` identifies its
mod as `NeoForge`. `ForkIdentity` checks that identity and exact loader version
before opening the bridge. The descriptor must depend on `forge` internally;
the IPC hello and MCS manifest report **`neoforge`**, `47.1.106`.

From `mc-bridge`, use Gradle 8.8 on JDK 21 with a JDK 17 toolchain:

```sh
./gradlew --configure-on-demand -PneoForge47Fork :bridge-neoforge-1.20.1:build
```

The fork retains Forge 47's SRG member names. This task compiles using the
same mapped Forge 47 API as the 1.20.1 adapter, then runs ForgeGradle's
`reobfJar`. It reads the shared Forge implementation without modifying that
module: a checked source-generation step changes only the platform identity
at bridge creation. The public-chat mixin, event subscriptions, commands,
telemetry and completion logic are shared. `releaseManifest` hashes the **final
reobfuscated bytes** and refuses a mismatched digest.

Verification used the official fork installer and a disposable, network-isolated
server, not the stock Forge server. See `verified.json` for the real hello,
physical stdin and panel command chat events and exact artifact hash. This run
did not connect a real player or assert all 62 historical fork builds. A random
Forge server is not a replacement for running the fork with its own
`libraries/net/neoforged/forge/1.20.1-47.1.106/unix_args.txt`.
