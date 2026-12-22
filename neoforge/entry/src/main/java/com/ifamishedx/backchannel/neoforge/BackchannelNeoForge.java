package com.ifamishedx.backchannel.neoforge;

import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.common.Mod;

/** NeoForge entry point: starts the client build for the running Minecraft version. */
@Mod(value = "backchannel", dist = Dist.CLIENT)
public final class BackchannelNeoForge {

    public BackchannelNeoForge(IEventBus modBus, ModContainer container) throws ReflectiveOperationException {
        Class.forName("com.ifamishedx.backchannel.neoforge." + Era.CURRENT + ".NeoForgeClient")
                .getMethod("start", IEventBus.class, ModContainer.class)
                .invoke(null, modBus, container);
    }
}
