# Building and testing RCON Client

RCON Client ships **one jar** for Fabric clients and for Paper, Purpur and Folia servers on every
supported Minecraft version. The build has the same structure as HungerBridge's.

## Layout

```
common/                 loader-independent core + tests
  RconConnection        the RCON protocol
  RconService           what the commands do; one worker thread for all network I/O
  RconConfig            rconclient.properties
  RconMessage           chat output model, rendered by each loader
paper/                  Paper/Purpur/Folia plugin + plugin.yml
fabric/
  fabric.mod.json       root Fabric mod "rconclient" (no code; nests the runtimes below)
  src/main/java         Fabric client code shared by every runtime
  variant.gradle        shared build setup of a runtime
  mc1_21/               runtime for Minecraft 1.21.11 (obfuscated; remapped to intermediary)
  mc26/                 runtime for Minecraft 26.1.2 - 26.4.x (Mojang names)
ci/                     tests on real servers and clients
```

## How one jar serves every loader and version

```
RCON-Client-<version>.jar
├── com/ifamishedx/rconclient/common/**               shared core
├── com/ifamishedx/rconclient/paper/**, plugin.yml    Paper / Purpur / Folia
├── fabric.mod.json                                   Fabric container mod "rconclient"
└── META-INF/jars/
    ├── rconclient-mc1_21.jar    depends on minecraft ~1.21.11
    └── rconclient-mc26.jar      depends on minecraft >=26.1.2 <26.5
```

* **Paper family**: reads `plugin.yml` and never looks at the Fabric files. The plugin is compiled
  against the oldest supported Paper API; newer Paper stays binary compatible with it.
* **Fabric**: Loader loads the nested runtime whose `minecraft` range matches and skips the other.
  The root mod requires `rconclient_runtime`, which every runtime provides, so an unsupported
  Minecraft version fails with Loader's "Incompatible mods" message. The runtimes use `common`
  from the root jar.
* What differs between Minecraft eras is in each runtime's `FabricCompat`.

## Building

Gradle must run on **JDK 25** (Loom requires it) and must also find **JDK 21**: standard install
locations, or `-Dorg.gradle.java.installations.paths=<jdk21>,<jdk25>`.

```bash
./gradlew build                          # tests + build/libs/RCON-Client-<version>.jar
./gradlew :common:test -Prc.commonOnly   # just the unit tests, without downloading Minecraft
```

## Testing on real servers and clients

```bash
python3 ci/boot_test.py --server paper --minecraft 26.3 --jar build/libs/RCON-Client-<version>.jar --java <jdk25>/bin/java
xvfb-run -a -s "-screen 0 1280x720x24" \
  python3 ci/client_test.py --minecraft 26.3 --jar build/libs/RCON-Client-<version>.jar --java <jdk25>/bin/java
```

* `boot_test.py` boots the server with the plugin and uses it from the console.
* `client_test.py` starts a real client, joins a local server and types into chat. By default the
  client runs the mod; `--server paper|purpur|folia` tests the plugin with an unmodified client.
  Needs Linux, `xvfb` and `xdotool`.

CI runs both for every supported version. Downloads are kept in `.test-cache/`.

## Releasing

Set `version` in `version.yaml` and add it to `CHANGELOG.md`. On the next push to `main`, CI
publishes it as a GitHub release if `run` is `true` and the version was not released before.

## Adding a Minecraft version

1. Add it to `rconclient.minecraftVersions` (`gradle.properties`) and to the matrices in
   `.github/workflows/build-and-release.yml`.
2. Fabric, if the existing runtime still works: widen its `minecraft` range in
   `fabric/<runtime>/src/main/resources/fabric.mod.json`.
3. Fabric, otherwise: copy `fabric/mc26` to `fabric/<new>` with its own version, `FabricCompat` and
   non-overlapping range, and include it in `settings.gradle.kts`.
4. Run the client and boot tests: API differences only show up at runtime.
