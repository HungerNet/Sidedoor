package com.ifamishedx.rconclient.fabric;

import com.ifamishedx.rconclient.common.RconConfig;
import com.ifamishedx.rconclient.common.RconMessage;
import com.ifamishedx.rconclient.common.RconService;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.fabricmc.fabric.api.client.message.v1.ClientSendMessageEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Fabric client entry point: commands, chat interception and lifecycle. */
public final class RconClientFabric implements ClientModInitializer {

    private static final Logger LOGGER = LoggerFactory.getLogger("rconclient");

    @Override
    public void onInitializeClient() {
        RconService service = new RconService(RconConfig.load(FabricLoader.getInstance().getConfigDir(), LOGGER), LOGGER);
        ChatMode chatMode = new ChatMode();
        service.autoConnect();

        ClientCommandRegistrationCallback.EVENT.register(
                (dispatcher, registryAccess) -> FabricCommands.register(dispatcher, service, chatMode));

        ClientSendMessageEvents.ALLOW_CHAT.register(message -> {
            if (!chatMode.intercepts()) return true;
            service.run(message, RconClientFabric::show);
            return false;
        });

        // The mode outlives a disconnect. Say so on join, before something meant as chat runs as a command.
        ClientPlayConnectionEvents.JOIN.register((listener, sender, client) -> {
            if (chatMode.isRcon()) show(RconMessage.info("Chat is still redirected to RCON. Use /ac for normal chat."));
        });

        ClientLifecycleEvents.CLIENT_STOPPING.register(client -> service.close());
    }

    /** Shows a message in the local player's chat; callable from any thread. */
    static void show(RconMessage message) {
        Minecraft client = Minecraft.getInstance();
        client.execute(() -> {
            if (client.player != null) FabricCompat.showMessage(client.player, FabricMessages.render(message));
        });
    }
}
