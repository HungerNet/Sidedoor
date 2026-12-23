package com.ifamishedx.sidedoor.fabric;

import com.ifamishedx.sidedoor.client.Sidedoor;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.message.v1.ClientSendMessageEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.fabricmc.fabric.api.client.rendering.v1.hud.VanillaHudElements;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.resources.Identifier;

/** Fabric client entry point. */
public final class SidedoorFabric implements ClientModInitializer {

    @Override
    public void onInitializeClient() {
        Sidedoor mod = Sidedoor.start(FabricLoader.getInstance().getConfigDir());
        ClientCommandRegistrationCallback.EVENT.register((dispatcher, registryAccess) -> mod.registerCommands(dispatcher));
        ClientSendMessageEvents.ALLOW_CHAT.register(message -> !mod.interceptChat(message));
        ClientPlayConnectionEvents.JOIN.register((listener, sender, client) -> mod.joinedServer());
        Keys.register(mod.toggleKey);
        Keys.register(mod.consoleKey);
        ClientTickEvents.END_CLIENT_TICK.register(client -> mod.tick());
        ClientLifecycleEvents.CLIENT_STOPPING.register(client -> mod.stop());
        HudElementRegistry.attachElementAfter(VanillaHudElements.CHAT,
                Identifier.fromNamespaceAndPath(Sidedoor.ID, "indicator"), new IndicatorElement());
    }
}
