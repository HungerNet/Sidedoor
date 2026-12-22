package com.ifamishedx.rconclient.paper;

import com.ifamishedx.rconclient.common.RconMessage;
import com.ifamishedx.rconclient.common.RconService;
import io.papermc.paper.event.player.AsyncChatEvent;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.event.Cancellable;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.AsyncPlayerChatEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.slf4j.Logger;

import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/** Per-player RCON chat mode: turns the chat of players who are in it into RCON commands. */
final class PaperChat implements Listener {

    static final String PERMISSION = "rconclient.use";

    private final RconService service;
    private final Logger logger;
    private final Set<UUID> rconMode = ConcurrentHashMap.newKeySet();
    private final Set<UUID> bypass = ConcurrentHashMap.newKeySet();

    PaperChat(RconService service, Logger logger) {
        this.service = service;
        this.logger = logger;
    }

    boolean isRcon(CommandSender sender) {
        return sender instanceof Player player && rconMode.contains(player.getUniqueId());
    }

    void setRcon(Player player, boolean rcon) {
        if (rcon) rconMode.add(player.getUniqueId());
        else rconMode.remove(player.getUniqueId());
    }

    /** Sends normal chat for a player who may be in RCON mode. */
    void sayNormally(Player player, String message) {
        bypass.add(player.getUniqueId());
        try {
            player.chat(message);
        } finally {
            bypass.remove(player.getUniqueId());
        }
    }

    /** Runs a command for {@code sender}. Everybody shares one RCON login, so log who used it. */
    void run(CommandSender sender, String command) {
        if (sender instanceof Player) logger.info("{} ran RCON command: {}", sender.getName(), command);
        service.run(command, message -> sender.sendMessage(PaperMessages.render(message)));
    }

    // Commands typed in RCON mode must not reach other chat plugins (Discord bridges, chat logs),
    // so they are taken at the lowest priority. Paper fires the legacy event before the modern one
    // whenever a plugin listens to it, hence both; whichever comes first cancels the message.

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onLegacyChat(@SuppressWarnings("deprecation") AsyncPlayerChatEvent event) {
        intercept(event.getPlayer(), event.getMessage(), event);
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onChat(AsyncChatEvent event) {
        intercept(event.getPlayer(), PlainTextComponentSerializer.plainText().serialize(event.originalMessage()), event);
    }

    private void intercept(Player player, String message, Cancellable event) {
        UUID id = player.getUniqueId();
        if (!rconMode.contains(id) || bypass.contains(id)) return;
        event.setCancelled(true);
        if (!player.hasPermission(PERMISSION)) { // lost it while in RCON mode; the text was not meant for chat
            rconMode.remove(id);
            player.sendMessage(PaperMessages.render(RconMessage.error("You may no longer use RCON. Chat returned to normal.")));
            return;
        }
        run(player, message);
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        rconMode.remove(event.getPlayer().getUniqueId());
    }
}
