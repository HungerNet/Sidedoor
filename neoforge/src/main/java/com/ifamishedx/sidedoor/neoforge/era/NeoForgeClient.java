package com.ifamishedx.sidedoor.neoforge.era;

import com.ifamishedx.sidedoor.client.Sidedoor;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.loading.FMLPaths;
import net.neoforged.neoforge.client.event.ClientChatEvent;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RegisterClientCommandsEvent;
import net.neoforged.neoforge.client.event.RegisterKeyMappingsEvent;
import net.neoforged.neoforge.client.gui.IConfigScreenFactory;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.GameShuttingDownEvent;

/** Connects the mod to NeoForge's events. The build moves this class into the package of its era. */
public final class NeoForgeClient {

    public static void start(IEventBus modBus, ModContainer container) {
        Sidedoor mod = Sidedoor.start(FMLPaths.CONFIGDIR.get());
        IEventBus bus = NeoForge.EVENT_BUS;
        bus.addListener(RegisterClientCommandsEvent.class, event -> mod.registerCommands(event.getDispatcher()));
        bus.addListener(ClientChatEvent.class, event -> {
            if (mod.interceptChat(event.getMessage())) event.setCanceled(true);
        });
        bus.addListener(ClientPlayerNetworkEvent.LoggingIn.class, event -> mod.joinedServer());
        modBus.addListener(RegisterKeyMappingsEvent.class, event -> {
            event.register(mod.toggleKey);
            event.register(mod.consoleKey);
        });
        bus.addListener(ClientTickEvent.Post.class, event -> mod.tick());
        bus.addListener(GameShuttingDownEvent.class, event -> mod.stop());
        IndicatorLayer.register(modBus);
        IConfigScreenFactory settings = (modContainer, parent) -> mod.settingsScreen(parent);
        container.registerExtensionPoint(IConfigScreenFactory.class, settings);
    }

    private NeoForgeClient() {}
}
