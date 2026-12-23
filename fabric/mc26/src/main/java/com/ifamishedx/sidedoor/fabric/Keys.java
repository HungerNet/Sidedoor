package com.ifamishedx.sidedoor.fabric;

import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.minecraft.client.KeyMapping;

/** Fabric API renamed this in its Minecraft 26 versions. Here: 26.1.2 to 26.3. */
final class Keys {

    static void register(KeyMapping key) {
        KeyMappingHelper.registerKeyMapping(key);
    }

    private Keys() {}
}
