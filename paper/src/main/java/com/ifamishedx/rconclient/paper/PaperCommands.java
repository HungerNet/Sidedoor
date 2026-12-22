package com.ifamishedx.rconclient.paper;

import com.ifamishedx.rconclient.common.RconMessage;
import com.ifamishedx.rconclient.common.RconService;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.ConsoleCommandSender;
import org.bukkit.command.RemoteConsoleCommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.entity.Player;

import java.util.Arrays;
import java.util.List;

/** {@code /rcon}, {@code /rc} and {@code /ac} (declared with their permission in plugin.yml). */
final class PaperCommands implements TabExecutor {

    private final RconService service;
    private final PaperChat chat;

    PaperCommands(RconService service, PaperChat chat) {
        this.service = service;
        this.chat = chat;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        // Command blocks and functions pass the permission check, but must not control another server.
        if (!(sender instanceof Player) && !isConsole(sender)) {
            reply(sender, RconMessage.error("Only players and the console can use /" + label));
            return true;
        }
        switch (command.getName()) {
            case "rcon" -> rcon(sender, args);
            case "rc" -> rc(sender, args);
            case "ac" -> ac(sender, args);
            default -> { return false; }
        }
        return true;
    }

    private void rcon(CommandSender sender, String[] args) {
        if (args.length == 0 || !args[0].equalsIgnoreCase("parameter")) {
            service.help(chat.isRcon(sender)).forEach(line -> reply(sender, line));
            return;
        }
        // The server writes every command a player enters to its log, including the password.
        if (!isConsole(sender)) {
            reply(sender, RconMessage.error("Use /rcon parameter in the server console: the password would be logged here."));
            return;
        }
        int port = args.length >= 4 ? parsePort(args[2]) : -1;
        if (port < 0) {
            reply(sender, RconMessage.error("Usage: rcon parameter <host> <port 1-65535> <password>"));
            return;
        }
        service.configure(args[1], port, rest(args, 3), message -> reply(sender, message));
    }

    private void rc(CommandSender sender, String[] args) {
        if (args.length > 0) {
            chat.run(sender, rest(args, 0));
        } else if (sender instanceof Player player) {
            chat.setRcon(player, true);
            reply(sender, RconMessage.info("Chat redirected to RCON mode"));
        } else {
            reply(sender, RconMessage.error("Usage: rc <command>"));
        }
    }

    private void ac(CommandSender sender, String[] args) {
        if (!(sender instanceof Player player)) {
            reply(sender, RconMessage.error("Only players have a chat mode"));
        } else if (args.length > 0) {
            chat.sayNormally(player, rest(args, 0));
        } else {
            chat.setRcon(player, false);
            reply(sender, RconMessage.info("Chat returned to normal"));
        }
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String label, String[] args) {
        boolean parameter = command.getName().equals("rcon") && args.length == 1 && isConsole(sender)
                && "parameter".startsWith(args[0].toLowerCase());
        return parameter ? List.of("parameter") : List.of();
    }

    private static boolean isConsole(CommandSender sender) {
        return sender instanceof ConsoleCommandSender || sender instanceof RemoteConsoleCommandSender;
    }

    private static int parsePort(String text) {
        try {
            int port = Integer.parseInt(text);
            return port >= 1 && port <= 65535 ? port : -1;
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    private static String rest(String[] args, int from) {
        return String.join(" ", Arrays.copyOfRange(args, from, args.length));
    }

    private static void reply(CommandSender sender, RconMessage message) {
        sender.sendMessage(PaperMessages.render(message));
    }
}
