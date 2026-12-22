pluginManagement {
    repositories {
        maven("https://maven.fabricmc.net/") // hosts Loom, so first
        gradlePluginPortal()
    }
    plugins {
        // One Loom for both Fabric variants: the remapping plugin for obfuscated Minecraft
        // (1.21.11 and older) and the plain plugin for unobfuscated Minecraft (26.1+).
        id("net.fabricmc.fabric-loom-remap") version "1.20.2"
        id("net.fabricmc.fabric-loom") version "1.20.2"
    }
}

rootProject.name = "RCON-Client"

// RCON Client ships ONE jar (see build.gradle, task universalJar). Its parts:
//   common        loader-independent core (RCON protocol, config, command behaviour)
//   paper         Paper / Purpur / Folia plugin, compiled once against the oldest supported Paper API
//   fabric:mc1_21 Fabric client runtime for obfuscated Minecraft (intermediary names, Loom remap)
//   fabric:mc26   Fabric client runtime for unobfuscated Minecraft 26.x (Mojang names)
// The Fabric runtimes are nested jars; Fabric Loader picks the one matching the game.
//
// -Prc.commonOnly configures only :common (no Minecraft download), for its unit tests.
include("common")

if (!providers.gradleProperty("rc.commonOnly").isPresent) {
    include("paper")
    include("fabric:mc1_21")
    include("fabric:mc26")
}
