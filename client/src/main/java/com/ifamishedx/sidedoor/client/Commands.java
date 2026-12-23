package com.ifamishedx.sidedoor.client;

import com.ifamishedx.sidedoor.common.ChatLine;
import com.ifamishedx.sidedoor.common.ConsoleService;
import com.ifamishedx.sidedoor.common.Endpoint;
import com.ifamishedx.sidedoor.common.SavedServer;
import com.mojang.brigadier.Command;
import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.ArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.builder.RequiredArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.suggestion.SuggestionProvider;
import net.minecraft.client.Minecraft;

import java.util.function.Consumer;
import java.util.function.Supplier;

import static com.mojang.brigadier.arguments.IntegerArgumentType.getInteger;
import static com.mojang.brigadier.arguments.IntegerArgumentType.integer;
import static com.mojang.brigadier.arguments.StringArgumentType.getString;
import static com.mojang.brigadier.arguments.StringArgumentType.greedyString;
import static com.mojang.brigadier.arguments.StringArgumentType.string;
import static com.mojang.brigadier.arguments.StringArgumentType.word;

/** The client-side commands {@code /sd} and {@code /ac}, for any loader's source type. */
final class Commands<S> {

    private final Sidedoor mod;
    private final ConsoleService service;

    Commands(Sidedoor mod) {
        this.mod = mod;
        this.service = mod.service;
    }

    void register(CommandDispatcher<S> dispatcher) {
        SuggestionProvider<S> savedServers = Compat.suggestions(builder -> {
            service.config().servers().forEach(server -> Sidedoor.suggest(builder, server.name()));
            return builder.buildFuture();
        });
        SuggestionProvider<S> shortcuts = Compat.suggestions(builder -> {
            service.config().shortcuts().keySet().forEach(name -> Sidedoor.suggest(builder, name));
            return builder.buildFuture();
        });

        // A word after /sd that is not one of ours is a console command, so only a few words are taken,
        // none of them a command of Minecraft. Console mode runs even those.
        dispatcher.register(literal("sd")
                .executes(run(context -> mod.setConsoleMode(true)))
                .then(argument("command", greedyString())
                        .suggests(Compat.suggestions(mod::suggest))
                        .executes(run(context -> service.run(getString(context, "command"), Sidedoor::show))))
                .then(literal("on").then(argument("servers and command", greedyString())
                        .suggests(Compat.suggestions(mod::suggestTargetsAndCommand))
                        .executes(run(context -> {
                            String[] parts = getString(context, "servers and command").strip().split("\\s+", 2);
                            if (parts.length == 2) service.runOn(parts[0], parts[1], Sidedoor::show);
                            else Sidedoor.show(ChatLine.error("Add a command: /sd on " + parts[0] + " <command>"));
                        }))))
                .then(literal("run").then(argument("shortcut", word()).suggests(shortcuts)
                        .executes(run(context -> service.runShortcut(getString(context, "shortcut"), null, Sidedoor::show)))
                        .then(argument("servers", greedyString()).suggests(Compat.suggestions(mod::suggestTargets))
                                .executes(run(context -> service.runShortcut(getString(context, "shortcut"),
                                        getString(context, "servers"), Sidedoor::show))))))
                .then(literal("shortcut")
                        .executes(run(context -> service.listShortcuts().forEach(Sidedoor::show)))
                        .then(literal("list").executes(run(context -> service.listShortcuts().forEach(Sidedoor::show))))
                        .then(literal("add").then(argument("name", word()).suggests(shortcuts)
                                .then(argument("command", greedyString()).suggests(Compat.suggestions(mod::suggest))
                                        .executes(run(context -> service.addShortcut(getString(context, "name"),
                                                getString(context, "command"), Sidedoor::show))))))
                        .then(literal("remove").then(argument("name", word()).suggests(shortcuts)
                                .executes(run(context -> service.removeShortcut(getString(context, "name"), Sidedoor::show))))))
                // Later: the chat screen closes itself after the command, and would close the settings instead.
                .then(literal("settings").executes(run(context -> {
                    Minecraft client = Minecraft.getInstance();
                    client.schedule(() -> Compat.setScreen(client, mod.settingsScreen(null)));
                })))
                .then(literal("console").executes(run(context -> Minecraft.getInstance().schedule(() -> mod.openConsole(null)))))
                .then(literal("server")
                        .executes(run(context -> service.help(mod.chatMode.isConsole()).forEach(Sidedoor::show)))
                        .then(literal("list").executes(run(context -> service.list().forEach(Sidedoor::show))))
                        .then(literal("use").then(argument("name", word()).suggests(savedServers)
                                .executes(run(context -> service.use(getString(context, "name"), Sidedoor::show)))))
                        .then(literal("remove").then(argument("name", word()).suggests(savedServers)
                                .executes(run(context -> service.remove(getString(context, "name"), Sidedoor::show)))))
                        .then(literal("link").then(argument("name", word()).suggests(savedServers)
                                .executes(run(context -> {
                                    String address = Sidedoor.gameAddress();
                                    if (address == null) Sidedoor.show(ChatLine.error("Join the Minecraft server first, then link it"));
                                    else service.link(getString(context, "name"), address, Sidedoor::show);
                                }))))
                        .then(literal("unlink").then(argument("name", word()).suggests(savedServers)
                                .executes(run(context -> service.link(getString(context, "name"), "", Sidedoor::show)))))
                        .then(literal("console").executes(run(context -> service.toggleStream(Sidedoor::show))))
                        .then(literal("add").then(argument("name", word())
                                .then(literal("rcon").then(rconArguments()))
                                .then(literal("hungerbridge").then(argument("pickup link", greedyString())
                                        .executes(run(context -> addHungerBridge(getString(context, "name"), getString(context, "pickup link"))))))))));

        dispatcher.register(literal("ac")
                .executes(run(context -> mod.setConsoleMode(false)))
                .then(argument("message", greedyString())
                        .executes(run(context -> {
                            var connection = Minecraft.getInstance().getConnection();
                            String message = getString(context, "message");
                            if (connection != null) mod.chatMode.bypass(() -> connection.sendChat(message));
                        }))));
    }

    /**
     * The host may be quoted (IPv6: "::1"). The password is the rest of the line, so it can contain
     * any character; a "word" argument allows only letters, digits and _ - . +
     */
    private RequiredArgumentBuilder<S, String> rconArguments() {
        return argument("host", string()).then(argument("port", integer(1, 65535)).then(argument("password", greedyString())
                .executes(run(context -> add(getString(context, "name"), () -> new Endpoint.Rcon(
                        getString(context, "host"), getInteger(context, "port"), getString(context, "password")))))));
    }

    /** {@code credentials}: a pickup link, or "address token-id secret". */
    private void addHungerBridge(String name, String credentials) {
        String[] words = credentials.strip().split("\\s+");
        if (words.length == 3) add(name, () -> new Endpoint.HungerBridge(words[0], words[1], words[2]));
        else service.pair(name, credentials, "", Sidedoor::show);
    }

    private void add(String name, Supplier<Endpoint> endpoint) {
        try {
            service.add(new SavedServer(name, endpoint.get()), Sidedoor::show);
        } catch (IllegalArgumentException e) {
            Sidedoor.show(ChatLine.error("Not added: " + e.getMessage()));
        }
    }

    private Command<S> run(Consumer<CommandContext<S>> action) {
        return context -> {
            action.accept(context);
            return Command.SINGLE_SUCCESS;
        };
    }

    private LiteralArgumentBuilder<S> literal(String name) {
        return LiteralArgumentBuilder.literal(name);
    }

    private <T> RequiredArgumentBuilder<S, T> argument(String name, ArgumentType<T> type) {
        return RequiredArgumentBuilder.argument(name, type);
    }
}
