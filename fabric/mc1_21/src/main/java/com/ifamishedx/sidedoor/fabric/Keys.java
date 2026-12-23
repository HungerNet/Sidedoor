package com.ifamishedx.sidedoor.fabric;

import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.minecraft.client.KeyMapping;

/** Fabric API renamed this in its Minecraft 26 versions. Here: 1.21.11. */
final class Keys {

    static void register(KeyMapping key) {
        KeyBindingHelper.registerKeyBinding(key);
    }

    private Keys() {}
}
