pluginManagement {
    repositories {
        maven("https://maven.fabricmc.net/") // hosts Loom, so first
        maven("https://maven.neoforged.net/releases/")
        gradlePluginPortal()
    }
    plugins {
        // One Loom for all Fabric runtimes: the remapping plugin for obfuscated Minecraft
        // (1.21.11 and older) and the plain plugin for unobfuscated Minecraft (26.1+).
        id("net.fabricmc.fabric-loom-remap") version "1.20.2"
        id("net.fabricmc.fabric-loom") version "1.20.2"
        id("net.neoforged.moddev") version "2.0.151"
    }
}

rootProject.name = "Backchannel"

// Backchannel ships ONE jar (see build.gradle, task universalJar). Its parts:
//   common          loader- and Minecraft-independent core: connections, servers, completion
//   client/         sources only: the client code every build below shares, and that of each era
//   fabric:<era>    Fabric runtime; nested jar, Fabric Loader picks the one matching the game
//   neoforge:entry  the @Mod class, which picks a client build at run time
//   neoforge:<era>  NeoForge client build, in a package of its own
//
// An era is a range of Minecraft versions one build can serve:
//   mc1_21 = 1.21.11, mc26 = 26.1.2 to 26.3, mc26_4 = 26.4.x
//
// -Pbc.commonOnly configures only :common (no Minecraft download), for its unit tests.
include("common")

if (!providers.gradleProperty("bc.commonOnly").isPresent) {
    include("neoforge:entry")
    for (era in listOf("mc1_21", "mc26", "mc26_4")) {
        include("fabric:$era")
        include("neoforge:$era")
    }
}
