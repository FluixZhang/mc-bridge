# NeoForge 26.x (Java 25)

This adapter targets **exact game + loader pairs**, not every future build whose version starts with 26. The five modules share `McsBridge26`; the advancement display accessor is compiled separately because `DisplayInfo` became a record in 26.3. Each release publishes a separate JAR, `neoforge.mods.toml` and MCS manifest, avoiding accidental cross-version combinations.

| Minecraft | NeoForge | Gradle project | Verification |
|---|---|---|---|
| 26.1 | 26.1.0.19-beta | `bridge-neoforge-26.1.0` | compiled/packaged against official installed runtime |
| 26.1.1 | 26.1.1.15-beta | `bridge-neoforge-26.1.1` | compiled/packaged against official installed runtime |
| 26.1.2 | 26.1.2.127 | `bridge-neoforge-26.1` | dedicated-server IPC smoke passed |
| 26.2 | 26.2.0.95 | `bridge-neoforge-26.2` | compiled/packaged against official installed runtime |
| 26.3 | 26.3.0.113 | `bridge-neoforge-26.3` | dedicated-server IPC smoke passed |

Use Gradle 8.8 on JDK 21, with `JAVA25_HOME` pointing to a JDK 25 for compilation. Point the project-specific runtime property from its `build.gradle` to the read-only server installation (including `unix_args.txt`, the patched server and universal JAR). Example:

```
gradle --offline --configure-on-demand -Pneoforge263Runtime=/path/to/runtime :bridge-neoforge-26.3:build
```

The smoke tests used disposable worlds and the actual final artifacts. They verified hello/version and advertised event families, measured TPS/MSPT and dimension data, command success/error, completion, and clean shutdown; they did not exercise player chat or advancement delivery with a connected client. Protocol 1, queue bounds and event formats remain unchanged. The backend recognizes Java 25 manifests; it also recognizes the known historical registration labelled `26.1` when the verified launch arguments actually target NeoForge `26.1.2.127`, without rewriting the instance database.
