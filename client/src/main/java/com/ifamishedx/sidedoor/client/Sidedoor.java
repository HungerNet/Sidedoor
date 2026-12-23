package com.ifamishedx.sidedoor.client;

import com.ifamishedx.sidedoor.common.ChatLine;
import com.ifamishedx.sidedoor.common.Completion;
import com.ifamishedx.sidedoor.common.Config;
import com.ifamishedx.sidedoor.common.ConsoleService;
import com.ifamishedx.sidedoor.common.SavedServer;
import com.mojang.blaze3d.platform.InputConstants;
import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.suggestion.Suggestions;
import com.mojang.brigadier.suggestion.SuggestionsBuilder;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CompletableFuture;

/** The mod itself. The Fabric and NeoForge entry points only connect it to their loader's events. */
public final class Sidedoor {

    public static final String ID = "sidedoor";
    private static final Logger LOGGER = LoggerFactory.getLogger(ID);
    private static Sidedoor instance;

    final ConsoleService service;
    final ChatMode chatMode = new ChatMode();
    /**
     * Switches console mode on and off; the loader's entry point registers it. The key is looked up
     * by name, because its number changed in Minecraft 26.3 and a constant would be compiled in.
     */
    public final KeyMapping toggleKey = new KeyMapping("key.sidedoor.toggle",
            InputConstants.getKey("key.keyboard.f8").getValue(), KeyMapping.Category.MULTIPLAYER);
    /** Opens the console window. */
    public final KeyMapping consoleKey = new KeyMapping("key.sidedoor.console",
            InputConstants.getKey("key.keyboard.f9").getValue(), KeyMapping.Category.MULTIPLAYER);
    final ConsoleScreen.State consoleState = new ConsoleScreen.State();

    private Sidedoor(Path configDirectory) {
        service = new ConsoleService(Config.load(configDirectory, LOGGER), LOGGER, Sidedoor::argumentValues);
    }

    /** Called once by the loader's entry point. */
    public static Sidedoor start(Path configDirectory) {
        instance = new Sidedoor(configDirectory);
        instance.service.autoConnect();
        return instance;
    }

    /** For mixins and screens; {@code null} until {@link #start}. */
    public static Sidedoor get() {
        return instance;
    }

    public void stop() {
        service.close();
    }

    public <S> void registerCommands(CommandDispatcher<S> dispatcher) {
        new Commands<S>(this).register(dispatcher);
    }

    /** Whether a chat message about to be sent went to the console instead. */
    public boolean interceptChat(String message) {
        if (!chatMode.intercepts()) return false;
        service.run(message, Sidedoor::show);
        return true;
    }

    /** Picks the console linked to this Minecraft server. */
    public void joinedServer() {
        String address = gameAddress();
        if (address != null) service.joined(address, Sidedoor::show);
        // The mode outlives a disconnect. Say so before something meant as chat runs as a command.
        if (chatMode.isConsole()) show(ChatLine.info("Chat still goes to the console" + ofActive() + ". Use /ac for normal chat."));
    }

    /** Address of the Minecraft server the player is on, as they entered it; {@code null} in singleplayer. */
    static String gameAddress() {
        ServerData server = Minecraft.getInstance().getCurrentServer();
        return server == null ? null : server.ip;
    }

    /** Call every tick: reacts to the hotkeys. */
    public void tick() {
        while (toggleKey.consumeClick()) setConsoleMode(!chatMode.isConsole());
        while (consoleKey.consumeClick()) openConsole(null);
    }

    void openConsole(Screen parent) {
        Compat.setScreen(Minecraft.getInstance(), new ConsoleScreen(this, parent));
    }

    void setConsoleMode(boolean console) {
        chatMode.setConsole(console);
        show(ChatLine.info(console ? "Chat now goes to the console" + ofActive() + ". Use /ac for normal chat." : "Chat is back to normal"));
    }

    private String ofActive() {
        SavedServer server = service.config().active();
        return server == null ? "" : " of " + server.name();
    }

    public Screen settingsScreen(Screen parent) {
        return new ServerListScreen(this, parent);
    }

    /** Shows a line in the local player's chat; callable from any thread. */
    static void show(ChatLine line) {
        Minecraft client = Minecraft.getInstance();
        client.execute(() -> {
            if (client.player != null) Compat.showMessage(client.player, ChatText.render(line));
        });
    }

    // --- completion ---------------------------------------------------------------------------

    /** Whether the chat screen should propose commands for {@code text}: it will go to the console. */
    public boolean completesChat(String text) {
        return chatMode.isConsole() && !text.isBlank() && !text.startsWith("/");
    }

    /**
     * Proposals for a console command that starts where {@code builder} does. Completes on the game's
     * own thread: Minecraft shows them right there, and drawing on any other thread crashes it.
     */
    public CompletableFuture<Suggestions> suggest(SuggestionsBuilder builder) {
        return service.complete(builder.getRemaining())
                .thenApplyAsync(completion -> suggestions(builder, completion), Minecraft.getInstance());
    }

    /** Proposals for {@code <servers> <command>}. The commands are those of the server in use. */
    CompletableFuture<Suggestions> suggestTargetsAndCommand(SuggestionsBuilder builder) {
        int space = builder.getRemaining().indexOf(' ');
        return space < 0 ? suggestTargets(builder) : suggest(builder.createOffset(builder.getStart() + space + 1));
    }

    /** Proposals for server names with commas in between, or "all". */
    CompletableFuture<Suggestions> suggestTargets(SuggestionsBuilder builder) {
        int comma = builder.getRemaining().lastIndexOf(',');
        List<String> before = List.of(builder.getRemainingLowerCase().substring(0, comma + 1).split(","));
        SuggestionsBuilder name = builder.createOffset(builder.getStart() + comma + 1);
        if (comma < 0) suggest(name, ConsoleService.ALL);
        for (SavedServer server : service.config().servers()) {
            if (!before.contains(server.name().toLowerCase())) suggest(name, server.name());
        }
        return name.buildFuture();
    }

    /** Proposes {@code value} if it continues what was typed. */
    static void suggest(SuggestionsBuilder builder, String value) {
        if (value.toLowerCase().startsWith(builder.getRemainingLowerCase())) builder.suggest(value);
    }

    private static Suggestions suggestions(SuggestionsBuilder builder, Completion completion) {
        SuggestionsBuilder word = builder.createOffset(builder.getStart() + completion.start());
        completion.values().forEach(word::suggest);
        return word.build();
    }

    /** IDs this client knows, for arguments whose name says what they are. */
    private static List<String> argumentValues(String argument) {
        return switch (argument) {
            case "item" -> ids(BuiltInRegistries.ITEM);
            case "block" -> ids(BuiltInRegistries.BLOCK);
            case "entity" -> ids(BuiltInRegistries.ENTITY_TYPE);
            case "effect" -> ids(BuiltInRegistries.MOB_EFFECT);
            default -> List.of();
        };
    }

    private static List<String> ids(Registry<?> registry) {
        return registry.keySet().stream().map(Object::toString).toList();
    }

    // --- indicator ----------------------------------------------------------------------------

    /** What the on-screen indicator says, or {@code null} to show none. */
    String indicatorText() {
        if (!chatMode.isConsole() || !service.config().indicator()) return null;
        SavedServer server = service.config().active();
        return server == null ? "Console mode" : server.endpoint().type() + " mode: " + server.name();
    }

    /** Green while connected, otherwise red. */
    int indicatorColor() {
        return service.isConnected() ? 0xFF55FF55 : 0xFFFF5555;
    }
}
