package com.ifamishedx.backchannel.client;

import com.ifamishedx.backchannel.common.ChatLine;
import com.ifamishedx.backchannel.common.ConsoleService;
import com.ifamishedx.backchannel.common.Endpoint;
import com.ifamishedx.backchannel.common.SavedServer;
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

/** The client-side commands {@code /rcon}, {@code /rc} and {@code /ac}, for any loader's source type. */
final class Commands<S> {

    private final Backchannel mod;
    private final ConsoleService service;

    Commands(Backchannel mod) {
        this.mod = mod;
        this.service = mod.service;
    }

    void register(CommandDispatcher<S> dispatcher) {
        SuggestionProvider<S> savedServers = Compat.suggestions(builder -> {
            for (SavedServer server : service.config().servers()) {
                if (server.name().toLowerCase().startsWith(builder.getRemainingLowerCase())) builder.suggest(server.name());
            }
            return builder.buildFuture();
        });

        dispatcher.register(literal("rcon")
                .executes(run(context -> service.help(mod.chatMode.isConsole()).forEach(Backchannel::show)))
                .then(literal("list").executes(run(context -> service.list().forEach(Backchannel::show))))
                .then(literal("use").then(argument("name", word()).suggests(savedServers)
                        .executes(run(context -> service.use(getString(context, "name"), Backchannel::show)))))
                .then(literal("remove").then(argument("name", word()).suggests(savedServers)
                        .executes(run(context -> service.remove(getString(context, "name"), Backchannel::show)))))
                .then(literal("console").executes(run(context -> service.toggleStream(Backchannel::show))))
                // Later: the chat screen closes itself after the command, and would close the settings instead.
                .then(literal("config").executes(run(context -> {
                    Minecraft client = Minecraft.getInstance();
                    client.schedule(() -> Compat.setScreen(client, mod.settingsScreen(null)));
                })))
                .then(literal("add").then(argument("name", word())
                        // The host may be quoted (IPv6: "::1"). The password is the rest of the line, so it can
                        // contain any character; a "word" argument allows only letters, digits and _ - . +
                        .then(literal("rcon").then(rconArguments(context -> getString(context, "name"))))
                        .then(literal("hungerbridge").then(argument("pickup link", greedyString())
                                .executes(run(context -> addHungerBridge(getString(context, "name"), getString(context, "pickup link"))))))))
                // The command of RCON Client 1.x
                .then(literal("parameter").then(rconArguments(context -> "default"))));

        dispatcher.register(literal("rc")
                .executes(run(context -> {
                    mod.chatMode.setConsole(true);
                    SavedServer server = service.config().active();
                    Backchannel.show(ChatLine.info("Chat now goes to the console" + (server == null ? "" : " of " + server.name())
                            + ". Use /ac for normal chat."));
                }))
                .then(argument("command", greedyString())
                        .suggests(Compat.suggestions(mod::suggest))
                        .executes(run(context -> service.run(getString(context, "command"), Backchannel::show)))));

        dispatcher.register(literal("ac")
                .executes(run(context -> {
                    mod.chatMode.setConsole(false);
                    Backchannel.show(ChatLine.info("Chat is back to normal"));
                }))
                .then(argument("message", greedyString())
                        .executes(run(context -> {
                            var connection = Minecraft.getInstance().getConnection();
                            String message = getString(context, "message");
                            if (connection != null) mod.chatMode.bypass(() -> connection.sendChat(message));
                        }))));
    }

    private RequiredArgumentBuilder<S, String> rconArguments(java.util.function.Function<CommandContext<S>, String> name) {
        return argument("host", string()).then(argument("port", integer(1, 65535)).then(argument("password", greedyString())
                .executes(run(context -> add(name.apply(context), () -> new Endpoint.Rcon(
                        getString(context, "host"), getInteger(context, "port"), getString(context, "password")))))));
    }

    /** {@code credentials}: a pickup link, or "address token-id secret". */
    private void addHungerBridge(String name, String credentials) {
        String[] words = credentials.strip().split("\\s+");
        if (words.length == 3) add(name, () -> new Endpoint.HungerBridge(words[0], words[1], words[2]));
        else service.pair(name, credentials, Backchannel::show);
    }

    private void add(String name, Supplier<Endpoint> endpoint) {
        try {
            service.add(new SavedServer(name, endpoint.get()), Backchannel::show);
        } catch (IllegalArgumentException e) {
            Backchannel.show(ChatLine.error("Not added: " + e.getMessage()));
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
