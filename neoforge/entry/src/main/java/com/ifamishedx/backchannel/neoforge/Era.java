package com.ifamishedx.backchannel.neoforge;

import net.neoforged.fml.loading.FMLLoader;

/**
 * Which of the client builds in this jar fits the running Minecraft version. NeoForge cannot
 * choose between nested jars by Minecraft version as Fabric Loader does, so each build has its
 * own package and this mod chooses.
 */
final class Era {

    /** Package name of the build: {@code com.ifamishedx.backchannel.neoforge.<era>}. */
    static final String CURRENT = of(FMLLoader.getCurrent().getVersionInfo().mcVersion());

    static String of(String minecraft) {
        if (minecraft.startsWith("1.21.")) return "mc1_21";
        return minecraft.matches("26\\.[123](\\D.*)?") ? "mc26" : "mc26_4";
    }

    private Era() {}
}
