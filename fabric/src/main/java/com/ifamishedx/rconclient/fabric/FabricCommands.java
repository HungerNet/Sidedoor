package com.ifamishedx.rconclient.fabric;

import com.ifamishedx.rconclient.common.RconMessage;
import com.ifamishedx.rconclient.common.RconService;
import com.mojang.brigadier.Command;
import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.context.CommandContext;
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource;
import net.minecraft.client.Minecraft;

import static com.ifamishedx.rconclient.fabric.FabricCompat.argument;
import static com.ifamishedx.rconclient.fabric.FabricCompat.literal;
import static com.mojang.brigadier.arguments.IntegerArgumentType.getInteger;
import static com.mojang.brigadier.arguments.IntegerArgumentType.integer;
import static com.mojang.brigadier.arguments.StringArgumentType.getString;
import static com.mojang.brigadier.arguments.StringArgumentType.greedyString;
import static com.mojang.brigadier.arguments.StringArgumentType.string;

/** The client-side commands {@code /rcon}, {@code /rc} and {@code /ac}. */
final class FabricCommands {

    static void register(CommandDispatcher<FabricClientCommandSource> dispatcher, RconService service, ChatMode chatMode) {
        dispatcher.register(literal("rcon")
                .executes(context -> {
                    service.help(chatMode.isRcon()).forEach(line -> feedback(context, line));
                    return Command.SINGLE_SUCCESS;
                })
                // The host may be quoted (IPv6: "::1"). The password is the rest of the line, so it can
                // contain any character; a "word" argument allows only letters, digits and _ - . +
                .then(literal("parameter")
                        .then(argument("host", string())
                                .then(argument("port", integer(1, 65535))
                                        .then(argument("password", greedyString())
                                                .executes(context -> {
                                                    service.configure(getString(context, "host"), getInteger(context, "port"),
                                                            getString(context, "password"), RconClientFabric::show);
                                                    return Command.SINGLE_SUCCESS;
                                                }))))));

        dispatcher.register(literal("rc")
                .executes(context -> {
                    chatMode.setRcon(true);
                    feedback(context, RconMessage.info("Chat redirected to RCON mode"));
                    return Command.SINGLE_SUCCESS;
                })
                .then(argument("command", greedyString())
                        .executes(context -> {
                            service.run(getString(context, "command"), RconClientFabric::show);
                            return Command.SINGLE_SUCCESS;
                        })));

        dispatcher.register(literal("ac")
                .executes(context -> {
                    chatMode.setRcon(false);
                    feedback(context, RconMessage.info("Chat returned to normal"));
                    return Command.SINGLE_SUCCESS;
                })
                .then(argument("message", greedyString())
                        .executes(context -> {
                            var connection = Minecraft.getInstance().getConnection();
                            if (connection == null) return 0;
                            String message = getString(context, "message");
                            chatMode.bypass(() -> connection.sendChat(message));
                            return Command.SINGLE_SUCCESS;
                        })));
    }

    private static void feedback(CommandContext<FabricClientCommandSource> context, RconMessage message) {
        context.getSource().sendFeedback(FabricMessages.render(message));
    }

    private FabricCommands() {}
}
