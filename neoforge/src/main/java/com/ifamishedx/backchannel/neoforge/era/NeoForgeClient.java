package com.ifamishedx.backchannel.neoforge.era;

import com.ifamishedx.backchannel.client.Backchannel;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.loading.FMLPaths;
import net.neoforged.neoforge.client.event.ClientChatEvent;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.RegisterClientCommandsEvent;
import net.neoforged.neoforge.client.gui.IConfigScreenFactory;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.GameShuttingDownEvent;

/** Connects the mod to NeoForge's events. The build moves this class into the package of its era. */
public final class NeoForgeClient {

    public static void start(IEventBus modBus, ModContainer container) {
        Backchannel mod = Backchannel.start(FMLPaths.CONFIGDIR.get());
        IEventBus bus = NeoForge.EVENT_BUS;
        bus.addListener(RegisterClientCommandsEvent.class, event -> mod.registerCommands(event.getDispatcher()));
        bus.addListener(ClientChatEvent.class, event -> {
            if (mod.interceptChat(event.getMessage())) event.setCanceled(true);
        });
        bus.addListener(ClientPlayerNetworkEvent.LoggingIn.class, event -> mod.joinedServer());
        bus.addListener(GameShuttingDownEvent.class, event -> mod.stop());
        IndicatorLayer.register(modBus);
        IConfigScreenFactory settings = (modContainer, parent) -> mod.settingsScreen(parent);
        container.registerExtensionPoint(IConfigScreenFactory.class, settings);
    }

    private NeoForgeClient() {}
}
