# Exact-runtime NeoForge builds

Use `-PneoRuntime` to compile the full bridge (including the required public-chat
mixin) against one **installed, unmodified dedicated-server runtime**. This is
an opt-in project: normal Gradle configuration does not scan for installations,
download a server, accept its EULA, or touch a world. The game/loader versions
and dependency classpath come from that installation's `unix_args.txt`.

From the bridge project root, using Gradle 8.8 on JDK 21:

```sh
# First install the official NeoForge installer into a disposable empty directory.
# Only one game/loader installation per directory. For 26.x set JAVA25_HOME.
./gradlew --offline --configure-on-demand -PneoRuntime=/path/to/test-server \
  :bridge-neoforge-runtime:jar
```

Find the candidate under `bridge-neoforge-runtime/build/<loader>/libs/`.
`jar` is not a compatibility claim. Run the isolated dedicated-server test in
`../bridge-neoforge-chat/tests/live.py` with those exact libraries, the built
JAR, a previously accepted test EULA, and the appropriate Java. Run with
`--player` for the 26.x protocol client. The result includes the loaded game,
loader and bridge versions, the artifact SHA-256 and observed chat records.

`verified.json` records the combinations that actually passed that test. Only
then can `:bridge-neoforge-runtime:releaseManifest` (also part of `build`) emit
a selector manifest for the **same game, loader, bridge version and JAR hash**.
If a source or compiler change produces a different digest, repeat the live
test; do not copy an old evidence row. Every manifest pins one game and one
loader. In the 0.1.21 stable candidates, the mod descriptor admits later
patches on the same NeoForge game line; beta candidates remain exact. The
evidence ledger has not been extended.

The existing 1.21.1 range ends at **21.1.265**; do not
publish a second 0.1.19 selector overlapping that range. There is no claim for
intervening untested 26.x betas, snapshots, or future loader patches.

## Why separate binaries?

* Older installers put only *changed* classes in `neoforge-…-server.jar`;
  the official remapped `server-…-srg.jar` supplies the remaining classes.
  Later installers supply a complete `minecraft-server-patched` artifact.
* Through 1.21.5, `ServerPlayer.level()` returns the base `Level`; on 1.21.2–5,
  that type no longer exposes `getGameRules()`. On 1.21.6 `serverLevel()` is
  gone and `level()` has a covariant return. Using the server-level type for
  game rules and compiling `level()` **per runtime** preserves the descriptors.
* 1.21.9–10 use authlib's `GameProfile.name()` record accessor, not `getName()`.
  The selected Java shim keeps the actor's actual profile name.
* 1.21.11 also moved game rules into `world.level.gamerules` and changed
  `ResourceKey.location()` to `identifier()`. It shares the 26.x API source,
  but compiles at Java 21 rather than 25. The existing separate `DisplayInfo`
  record accessor is used starting at 26.3. Nothing dispatches by reflection.

## Evidence and limits

See [`verified.json`](verified.json) for exact pairs and artifact hashes.
All rows used disposable worlds in network-isolated containers; checks included
hello, telemetry reception, command success and failure, and exactly-once public
server chat from both physical stdin and IPC. The 26.x rows additionally used a
real loopback game client to check public player chat and `/say`, while excluding
private whispers and general system messages. A server-only smoke is not evidence
of player-side behavior. None of these builds has been installed into production.

1.20.3 uses Java 17, phase-bearing tick events and `META-INF/mods.toml`.
On 20.3.8-beta, compiling the modern chat tag injection was not sufficient:
FML 1.0.16 failed during server startup with `NoClassDefFoundError` for
`org.spongepowered.asm.synthetic.args.Args$1`. The 1.20.3-only mixin now
modifies just the predicate argument and obtains the enclosing command source
and chat type via `@Local` from that loader's bundled MixinExtras. It does not
replace the delivery call, log messages, or bundle another MixinExtras copy.
The replacement passed the dedicated-server chat test. 1.20.5 already has the
split tick API and uses Java 21 and the modern mixin without that workaround.

To repeat the stricter IPC parity test on a generated manifest (in the same
isolated test environment), run:

```sh
python3 tests/parity_smoke.py --loader neoforge \
  --manifest bridge-neoforge-runtime/build/21.0.167/libs/manifest.json \
  --seed /path/to/test-server --eula /path/to/preaccepted-test-eula.txt \
  --mc 1.21 --loader-version 21.0.167 --java /path/to/jdk21/bin/java
```

Use `--player` on the 26.x pairs. Check the exact installed JAR against the
release manifest, measured ticks/TPS/MSPT, dimension counts, output and
callbacks, suggestions and invalid UTF-16 cursor rejection, chat attribution,
and clean shutdown. `python3 bridge-neoforge-chat/tests/ranges.py --all-runtimes`
checks all built JARs, their selectors and bytes, and checks for overlap with
other same-version NeoForge releases. There is no automated deployment step.

All 21 rows passed the parity probe as well as the chat probe; each row records
observed frame counts and clean exit. The 1.20.1 `net.neoforged:forge` fork
predates these runtime layouts and is a [separate SRG build](../bridge-neoforge-1.20.1/README.md).
