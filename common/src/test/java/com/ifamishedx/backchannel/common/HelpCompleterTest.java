package com.ifamishedx.backchannel.common;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.builder.RequiredArgumentBuilder;
import com.mojang.brigadier.tree.CommandNode;
import com.mojang.brigadier.tree.LiteralCommandNode;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Against a real Brigadier dispatcher, with help implemented as in Minecraft's HelpCommand. */
class HelpCompleterTest {

    private final CommandDispatcher<Object> dispatcher = new CommandDispatcher<>();
    private final List<String> requests = new ArrayList<>();
    private String helpName = "help";
    private String separator = "";

    HelpCompleterTest() {
        dispatcher.register(literal("seed").executes(c -> 1));
        dispatcher.register(literal("say").then(greedy("message").executes(c -> 1)));
        LiteralCommandNode<Object> msg = dispatcher.register(literal("msg").then(word("targets").then(greedy("message").executes(c -> 1))));
        dispatcher.register(literal("tell").redirect(msg));
        dispatcher.register(literal("gamemode").then(word("gamemode").executes(c -> 1).then(word("target").executes(c -> 1))));
        dispatcher.register(literal("clear").executes(c -> 1).then(word("targets").executes(c -> 1).then(word("item").executes(c -> 1))));
        dispatcher.register(literal("time").then(literal("set").then(literal("day").executes(c -> 1)).then(literal("night").executes(c -> 1)))
                .then(literal("query").then(literal("day").executes(c -> 1))));
        LiteralCommandNode<Object> execute = dispatcher.register(literal("execute"));
        dispatcher.register(literal("execute")
                .then(literal("run").redirect(dispatcher.getRoot()))
                .then(literal("as").then(word("targets").redirect(execute)))
                .then(literal("at").then(word("targets").redirect(execute)))
                .then(literal("facing").then(word("x").redirect(execute))));
    }

    private static LiteralArgumentBuilder<Object> literal(String name) {
        return LiteralArgumentBuilder.literal(name);
    }

    private static RequiredArgumentBuilder<Object, String> word(String name) {
        return RequiredArgumentBuilder.argument(name, StringArgumentType.string());
    }

    private static RequiredArgumentBuilder<Object, String> greedy(String name) {
        return RequiredArgumentBuilder.argument(name, StringArgumentType.greedyString());
    }

    private final HelpCompleter completer = new HelpCompleter(new Connection() {
        @Override
        public String execute(String command) {
            requests.add(command);
            if (!command.equals(helpName) && !command.startsWith(helpName + " ")) return "Unknown or incomplete command, see below for error";
            CommandNode<Object> node = dispatcher.getRoot();
            String prefix = "";
            if (!command.equals(helpName)) {
                var parsed = dispatcher.parse(command.substring(helpName.length() + 1), new Object());
                if (parsed.getContext().getNodes().isEmpty()) return "Unknown command or insufficient permissions";
                node = parsed.getContext().getNodes().get(parsed.getContext().getNodes().size() - 1).getNode();
                prefix = parsed.getReader().getString() + " ";
            }
            StringBuilder out = new StringBuilder();
            for (String usage : dispatcher.getSmartUsage(node, new Object()).values()) {
                out.append(out.isEmpty() ? "" : separator).append('/').append(prefix).append(usage);
            }
            return out.toString();
        }

        @Override
        public List<String> players() {
            return List.of("Alex", "Steve");
        }

        @Override
        public boolean isUsable() {
            return true;
        }

        @Override
        public boolean isClosed() {
            return false;
        }

        @Override
        public void close() {}
    }, argument -> argument.equals("item") ? List.of("minecraft:stone", "minecraft:apple") : List.of());

    private void expect(String input, String... values) throws ConsoleException {
        Completion completion = completer.complete(input);
        assertEquals(List.of(values), completion.values().stream().sorted().toList(), input);
        if (values.length > 0) assertEquals(input.lastIndexOf(' ') + 1, completion.start() - (input.startsWith("/") ? 1 : 0), input);
    }

    private void expectEverything() throws ConsoleException {
        expect("", "clear", "execute", "gamemode", "msg", "say", "seed", "tell", "time");
        expect("s", "say", "seed");
        expect("/S", "say", "seed");
        expect("time ", "query", "set");
        expect("time set n", "night");
        expect("time set night ");
        expect("time query ", "day");
        expect("gamemode c", "creative");
        expect("gamemode creative al", "Alex");
        expect("gamemode creative @", "@a", "@e", "@p", "@r");
        expect("clear Alex ", "minecraft:apple", "minecraft:stone");
        expect("clear Alex st", "minecraft:stone");
        expect("tell St", "Steve");
        expect("tell Steve hel");
        expect("nonsense ");
        expect("time  ");
    }

    @Test
    void completesOverRcon() throws Exception {
        expectEverything();
    }

    @Test
    void completesWithLineBreaksAndNamespace() throws Exception {
        helpName = "minecraft:help";
        separator = "\n";
        expectEverything();
        assertTrue(requests.stream().allMatch(request -> request.startsWith("minecraft:help")));
    }

    /** Paper lists every command twice. The one typed must not lose to its namespaced twin. */
    @Test
    void matchesCommandsFromTheirBeginning() throws Exception {
        dispatcher.register(literal("minecraft:seed").executes(c -> 1));
        expect("see", "seed");
        expect("minecraft:s", "minecraft:seed");
    }

    @Test
    void followsRedirects() throws Exception {
        expect("execute a", "as", "at");
        expect("execute as @a[name=\"x y\", limit=1] at Alex r", "run");
        expect("execute facing 1 ~ ^-2.5 a", "as", "at");
        expect("execute as Alex run time s", "set");
        expect("execute run execute run gamemode sp", "spectator");
    }

    @Test
    void asksOncePerWord() throws Exception {
        for (String typed : List.of("t", "ti", "time", "time ", "time s", "time se", "time set", "time set ", "time set d")) completer.complete(typed);
        assertEquals(List.of("minecraft:help", "help", "help time", "help time set"), requests);
        requests.clear();
        for (String typed : List.of("say a", "say a b", "say a b c")) completer.complete(typed);
        assertEquals(List.of("help say"), requests, "free text is not looked up");
    }

    @Test
    void parsesPlayerLists() {
        assertEquals(List.of("Alex", "Steve"), RconConnection.parsePlayers("There are 2 of a max of 20 players online: Alex, Steve"));
        assertEquals(List.of(), RconConnection.parsePlayers("There are 0 of a max of 20 players online: "));
        assertEquals(List.of(), RconConnection.parsePlayers("Unknown command: x"));
    }
}
