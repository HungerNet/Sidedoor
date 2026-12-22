plugins {
    id("net.fabricmc.fabric-loom-remap")
}

// Obfuscated Minecraft 1.21.11: compiled in Mojang names, remapped to intermediary (the namespace
// Fabric Loader runs obfuscated versions in).
apply(from = "../variant.gradle")

dependencies {
    minecraft("com.mojang:minecraft:1.21.11")
    mappings(loom.officialMojangMappings())
    modImplementation("net.fabricmc:fabric-loader:0.19.2")
    modImplementation("net.fabricmc.fabric-api:fabric-api:0.141.7+1.21.11")
    modCompileOnly("com.terraformersmc:modmenu:17.0.0") { isTransitive = false }
}
