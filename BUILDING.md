# Building and testing Sidedoor

Sidedoor ships **one jar** for Fabric and NeoForge on every supported Minecraft version. The
build follows the structure of HungerBridge's.

## Layout

An *era* is a range of Minecraft versions that one build can serve: `mc1_21` (1.21.11), `mc26`
(26.1.2 to 26.3) and `mc26_4` (26.4.x).

```
common/                 core without Minecraft or loader code, + tests
  Connection            a server's console: RconConnection, HungerBridgeConnection
  ConsoleService        what the commands do; one worker thread for all network I/O
  ConsoleStream         HungerBridge's live console
  HelpCompleter         Tab completion from the server's help command
  Config                sidedoor.json: saved servers and settings
client/                 sources only: Minecraft code for both loaders
  src/                  commands, screens, console window, indicator, mixins
  <era>/                Compat and Layer: the calls that differ between eras
fabric/
  fabric.mod.json       root Fabric mod "sidedoor" (nests the runtimes below)
  src/                  entry point and Mod Menu integration
  <era>/                one Fabric runtime per era
neoforge/
  entry/                neoforge.mods.toml, the @Mod class, the choice of the era
  src/                  the client's connection to NeoForge's events
  <era>/                one NeoForge client build per era
ci/                     test with real servers and clients
```

## How one jar serves every loader and version

```
Sidedoor-<version>.jar
├── com/ifamishedx/sidedoor/common/**            core, both loaders
├── fabric.mod.json                                 Fabric mod "sidedoor"
├── META-INF/jars/sidedoor-<era>.jar             Fabric runtimes
├── META-INF/neoforge.mods.toml                     NeoForge mod "sidedoor"
├── com/ifamishedx/sidedoor/neoforge/*           NeoForge entry point
└── com/ifamishedx/sidedoor/neoforge/<era>/**    NeoForge client builds
```

* **Fabric** Loader loads the nested runtime whose `minecraft` range matches and skips the others.
  The root mod requires `sidedoor_runtime`, which every runtime provides, so an unsupported
  Minecraft version fails with Loader's "Incompatible mods" message.
* **NeoForge** cannot choose nested jars by Minecraft version. So `neoforge/variant.gradle` moves
  the sources of each era into a package of its own, `SidedoorNeoForge` starts the right one by
  reflection, and `EraMixinPlugin` activates only its mixins.
* The settings screens use nothing but plain widgets: how a screen draws changed in almost every version.
  The console window draws itself, but only through `Canvas`, which `Compat` implements for each era.
* Look keys and mouse buttons up by name (`InputConstants.getKey`). Their numbers changed in 26.3, and
  the compiler copies constants into the jar.

## Building

Gradle must run on **JDK 25** (Loom requires it) and must also find **JDK 21**: standard install
locations, or `-Dorg.gradle.java.installations.paths=<jdk21>,<jdk25>`.

```bash
./gradlew build                          # tests + build/libs/Sidedoor-<version>.jar
./gradlew :common:test -Pbc.commonOnly   # just the unit tests, without downloading Minecraft
```

`common/src/test/resources/protocol-vectors.json` is a copy of HungerBridge's own test vectors.

## Testing with real servers and clients

```bash
xvfb-run -a -s "-screen 0 1280x720x24" python3 ci/client_test.py --loader neoforge --server paper \
  --minecraft 26.3 --jar build/libs/Sidedoor-<version>.jar --java <jdk25>/bin/java
```

Starts a server and a real client with the mod, joins, and uses the mod by keyboard. `--server
vanilla` tests RCON; `--server paper` also tests HungerBridge, which it installs there. Needs
Linux, `xvfb`, `xdotool` and ImageMagick. CI runs it for every version, loader and server.
Downloads are kept in `.test-cache/`.

## Releasing

Set `version` in `version.yaml` and add it to `CHANGELOG.md`. On the next push to `main`, CI
publishes it as a GitHub release if `run` is `true` and the version was not released before.

## Adding a Minecraft version

1. Add it to the matrix in `.github/workflows/build-and-release.yml`.
2. If the newest era still works: widen the `minecraft` range in its
   `fabric/<era>/src/main/resources/fabric.mod.json` and `neoForgeMinecraftRange` in `build.gradle`.
3. Otherwise add an era: copy the newest `<era>` directory in `client/`, `fabric/` and `neoforge/`,
   and add it to `settings.gradle.kts`, `Era.java`, `neoforge.mods.toml` (with its mixins JSON) and
   the ranges above.
4. Run the client test: API differences only show up at runtime.
