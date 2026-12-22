package com.ifamishedx.rconclient.paper;

import com.ifamishedx.rconclient.common.RconConfig;
import com.ifamishedx.rconclient.common.RconService;
import org.bukkit.command.PluginCommand;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.Objects;

/**
 * Paper / Purpur / Folia entry point. All players share the one RCON server the console
 * configured; the chat mode is per player.
 *
 * <p>Folia needs no special handling: RCON runs on its own thread, and sending a message to a
 * player is allowed from any thread.
 */
public final class RconClientPlugin extends JavaPlugin {

    private RconService service;

    @Override
    public void onEnable() {
        service = new RconService(RconConfig.load(getDataFolder().toPath(), getSLF4JLogger()), getSLF4JLogger());
        PaperChat chat = new PaperChat(service, getSLF4JLogger());
        PaperCommands commands = new PaperCommands(service, chat);
        for (String name : new String[] {"rcon", "rc", "ac"}) {
            PluginCommand command = Objects.requireNonNull(getCommand(name), name);
            command.setExecutor(commands);
            command.setTabCompleter(commands);
        }
        getServer().getPluginManager().registerEvents(chat, this);
        service.autoConnect();
    }

    @Override
    public void onDisable() {
        if (service != null) service.close();
    }
}
