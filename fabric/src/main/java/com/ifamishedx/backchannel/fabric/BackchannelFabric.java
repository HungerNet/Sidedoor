package com.ifamishedx.backchannel.fabric;

import com.ifamishedx.backchannel.client.Backchannel;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.fabricmc.fabric.api.client.message.v1.ClientSendMessageEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.fabricmc.fabric.api.client.rendering.v1.hud.VanillaHudElements;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.resources.Identifier;

/** Fabric client entry point. */
public final class BackchannelFabric implements ClientModInitializer {

    @Override
    public void onInitializeClient() {
        Backchannel mod = Backchannel.start(FabricLoader.getInstance().getConfigDir());
        ClientCommandRegistrationCallback.EVENT.register((dispatcher, registryAccess) -> mod.registerCommands(dispatcher));
        ClientSendMessageEvents.ALLOW_CHAT.register(message -> !mod.interceptChat(message));
        ClientPlayConnectionEvents.JOIN.register((listener, sender, client) -> mod.joinedServer());
        ClientLifecycleEvents.CLIENT_STOPPING.register(client -> mod.stop());
        HudElementRegistry.attachElementAfter(VanillaHudElements.CHAT,
                Identifier.fromNamespaceAndPath(Backchannel.ID, "indicator"), new IndicatorElement());
    }
}
