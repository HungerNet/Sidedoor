plugins {
    id("net.fabricmc.fabric-loom")
}

// Unobfuscated Minecraft 26.1.2 to 26.3 (Mojang names, no remapping). Compiled against the oldest version of
// the range: the classes it uses are binary compatible across it. A Java 25 toolchain reads
// Minecraft 26's class files; the output stays Java 21 bytecode (root build.gradle).
apply(from = "../variant.gradle")

java {
    toolchain.languageVersion = JavaLanguageVersion.of(25)
}

dependencies {
    minecraft("com.mojang:minecraft:26.1.2")
    implementation("net.fabricmc:fabric-loader:0.19.2")
    implementation("net.fabricmc.fabric-api:fabric-api:0.155.5+26.1.2")
    compileOnly("com.terraformersmc:modmenu:18.0.2") { isTransitive = false }
}
