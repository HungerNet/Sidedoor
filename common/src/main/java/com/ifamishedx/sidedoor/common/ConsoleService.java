package com.ifamishedx.sidedoor.common;

import org.slf4j.Logger;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.regex.Pattern;

/**
 * Everything the commands and screens do that does not depend on Minecraft. Network I/O runs on
 * one worker thread (and that of {@link Broadcast}), so the game never waits for it and commands
 * reach the server in the order they were entered. Replies may arrive on any thread; the client moves them to the game's.
 */
public final class ConsoleService {

    /** Instead of a list of servers: every saved one. */
    public static final String ALL = "all";

    private static final int CONNECT_TIMEOUT_MS = 5_000;
    private static final int READ_TIMEOUT_MS = 10_000;
    private static final int MAX_QUEUED = 64;
    private static final ChatLine TOO_MANY = ChatLine.error("Not sent: too many commands are waiting for the server");
    /** Also those of older versions: someone may still type them out of habit. */
    private static final Pattern SECRET_COMMAND = Pattern.compile("^/((sd|bdc)\\s+server\\s+add|rcon\\s+(add|parameter))\\s+\\S");
    /** How long completion rests after a failure, so typing does not hammer a server that is down. */
    private static final long COMPLETION_PAUSE_NANOS = TimeUnit.SECONDS.toNanos(30);
    /** Commands can change while connected (a reload), so what completion learned expires. */
    private static final long COMPLETION_AGE_NANOS = TimeUnit.MINUTES.toNanos(5);

    private final Config config;
    private final Logger logger;
    private final Function<String, List<String>> argumentValues;
    private final ThreadPoolExecutor worker;
    private final Broadcast broadcast;
    private final AtomicInteger completions = new AtomicInteger();
    private volatile Link link;
    private final AtomicInteger running = new AtomicInteger();
    private final Map<String, ConsoleLog> logs = new ConcurrentHashMap<>();
    private volatile ConsoleStream stream;
    private boolean watching;
    private volatile boolean closed;
    private SavedServer completionFailed;
    private long completionFailedAt;

    /** An open connection, whose it is, and what completion learned over it. */
    private static final class Link {
        final SavedServer server;
        final Connection connection;
        HelpCompleter completer;
        long completerCreated;

        Link(SavedServer server, Connection connection) {
            this.server = server;
            this.connection = connection;
        }
    }

    /** {@code argumentValues}: what the client can propose for a command argument of that name. */
    public ConsoleService(Config config, Logger logger, Function<String, List<String>> argumentValues) {
        this.config = config;
        this.logger = logger;
        this.argumentValues = argumentValues;
        this.worker = new ThreadPoolExecutor(1, 1, 30, TimeUnit.SECONDS, new LinkedBlockingQueue<>(MAX_QUEUED), task -> {
            Thread thread = new Thread(task, "Sidedoor");
            thread.setDaemon(true);
            return thread;
        });
        worker.allowCoreThreadTimeOut(true);
        this.broadcast = new Broadcast(MAX_QUEUED, CONNECT_TIMEOUT_MS, READ_TIMEOUT_MS, logger);
    }

    public Config config() {
        return config;
    }

    // --- servers ------------------------------------------------------------------------------

    /** Connects to the active server in the background; only the log tells the result. */
    public void autoConnect() {
        SavedServer server = config.active();
        if (server == null) return;
        submit(() -> {
            try {
                connect(server);
                logger.info("Connected to {} ({})", server.name(), server.endpoint());
            } catch (ConsoleException e) {
                logger.warn("Could not connect to {}: {}. The next command tries again.", server.name(), e.getMessage());
            }
        }, message -> {});
    }

    /** Saves {@code server}, replacing one of the same name (but not its link), and switches to it. */
    public void add(SavedServer server, Consumer<ChatLine> reply) {
        SavedServer replaced = config.find(server.name());
        boolean keepLink = replaced != null && server.gameAddress().isEmpty();
        reportSaved(config.put(null, keepLink ? server.linkedTo(replaced.gameAddress()) : server), reply);
        use(server.name(), reply);
    }

    /** Redeems a HungerBridge pickup link, then {@link #add}s the server. */
    public void pair(String name, String link, String gameAddress, Consumer<ChatLine> reply) {
        reply.accept(ChatLine.info("Fetching the token..."));
        submit(() -> {
            try {
                Endpoint endpoint = HungerBridgeConnection.pair(link, CONNECT_TIMEOUT_MS, READ_TIMEOUT_MS);
                add(new SavedServer(name, endpoint, gameAddress), reply);
            } catch (ConsoleException | IllegalArgumentException e) {
                reply.accept(ChatLine.error("Not added: " + e.getMessage()));
            }
        }, reply);
    }

    /** Sends commands to that server from now on, and tells whether it can be reached. */
    public void use(String name, Consumer<ChatLine> reply) {
        SavedServer server = config.find(name);
        if (server == null) {
            reply.accept(unknown(name));
            return;
        }
        reportSaved(config.setActive(server.name()), reply);
        serversChanged();
        reply.accept(ChatLine.info("Connecting to " + server.name() + " (" + server.endpoint().address() + ")..."));
        submit(() -> {
            try {
                connect(server);
                reply.accept(ChatLine.success("Connected to " + server.name()));
            } catch (ConsoleException e) {
                log(server).add(ConsoleLog.Kind.FAILURE, "Connection failed: " + e.getMessage());
                reply.accept(ChatLine.error("Connection failed: " + e.getMessage()));
            }
        }, reply);
    }

    /**
     * Call on joining a Minecraft server: switches to the console linked to that address. Without
     * one, or if it is in use already, nothing changes.
     */
    public void joined(String gameAddress, Consumer<ChatLine> reply) {
        SavedServer server = config.linkedTo(gameAddress);
        if (server == null || server.equals(config.active())) return;
        reportSaved(config.setActive(server.name()), reply);
        serversChanged();
        reply.accept(ChatLine.info("Console commands now go to " + server.name()));
        submit(() -> {
            try {
                connected(server);
            } catch (ConsoleException e) {
                reply.accept(ChatLine.error("Could not connect to " + server.name() + ": " + e.getMessage()));
            }
        }, reply);
    }

    /** From now on, joining the Minecraft server at {@code gameAddress} picks that console. Empty: no longer. */
    public void link(String name, String gameAddress, Consumer<ChatLine> reply) {
        SavedServer server = config.find(name);
        if (server == null) {
            reply.accept(unknown(name));
            return;
        }
        SavedServer linked = server.linkedTo(gameAddress);
        reportSaved(config.put(null, linked), reply);
        reply.accept(ChatLine.info(linked.gameAddress().isEmpty()
                ? server.name() + " is no longer picked automatically"
                : "Joining " + linked.gameAddress() + " now picks " + server.name()));
    }

    public void remove(String name, Consumer<ChatLine> reply) {
        SavedServer server = config.find(name);
        if (server == null) {
            reply.accept(unknown(name));
            return;
        }
        reportSaved(config.remove(server.name()), reply);
        logs.remove(server.name().toLowerCase(Locale.ROOT));
        serversChanged();
        reply.accept(ChatLine.info("Removed " + server.name()));
    }

    /** Call after changing the servers in {@link #config()}: drops what no longer belongs to the active one. */
    public void serversChanged() {
        SavedServer active = config.active();
        followActive();
        Link current = link;
        if (current != null && !current.server.sameConsole(active)) submit(() -> {
            Link now = link;
            if (now != null && !now.server.sameConsole(config.active())) disconnect();
        }, message -> {});
    }

    private static ChatLine unknown(String name) {
        return ChatLine.error("There is no server called " + name + ". See /sd server list");
    }

    private static void reportSaved(boolean saved, Consumer<ChatLine> reply) {
        if (!saved) reply.accept(ChatLine.error("Could not save the change; it is lost on exit (see the log)"));
    }

    // --- commands -----------------------------------------------------------------------------

    /** {@code /sd <command>} and chat in console mode: runs one command and replies with its output. */
    public void run(String command, Consumer<ChatLine> reply) {
        String line = command.strip();
        if (line.isEmpty()) return;
        // Decided now, not when the worker gets to it: the player may switch servers in between.
        SavedServer server = config.active();
        if (server == null) {
            reply.accept(ChatLine.error("No server selected. Use /sd server to see how to add one."));
            return;
        }
        log(server).add(ConsoleLog.Kind.COMMAND, line);
        reply.accept(ChatLine.from(server, ChatLine.Color.GRAY, "> " + line));
        running.incrementAndGet();
        submit(() -> {
            try {
                answered(server, connected(server).connection.execute(line), reply);
            } catch (ConsoleException e) {
                disconnect();
                logger.warn("Command on {} failed: {}", server.name(), e.getMessage());
                failed(server, e.getMessage(), reply);
            } finally {
                running.decrementAndGet();
            }
        }, rejected -> {
            running.decrementAndGet();
            log(server).add(ConsoleLog.Kind.FAILURE, "Not sent: too many commands are waiting");
            reply.accept(rejected);
        });
    }

    private void answered(SavedServer server, String output, Consumer<ChatLine> reply) {
        String text = output.stripTrailing();
        if (text.isEmpty()) text = "(no response)";
        log(server).add(ConsoleLog.Kind.OUTPUT, text);
        reply.accept(ChatLine.from(server, ChatLine.Color.GREEN, text));
    }

    private void failed(SavedServer server, String reason, Consumer<ChatLine> reply) {
        log(server).add(ConsoleLog.Kind.FAILURE, reason);
        reply.accept(ChatLine.from(server, ChatLine.Color.RED, reason));
    }

    /** Whether the answer to a command is still to come. */
    public boolean isRunning() {
        return running.get() > 0;
    }

    /** What was run on that server since the game started, and its live console. */
    public ConsoleLog log(SavedServer server) {
        return logs.computeIfAbsent(server.name().toLowerCase(Locale.ROOT), name -> new ConsoleLog());
    }

    /**
     * {@code /sd on <servers> <command>}: runs one command on several servers, given as names with
     * commas in between or {@link #ALL}. If one name is wrong, it runs on none.
     */
    public void runOn(String targets, String command, Consumer<ChatLine> reply) {
        String line = command.strip();
        if (line.isEmpty()) return;
        Set<SavedServer> servers = new LinkedHashSet<>();
        if (targets.equalsIgnoreCase(ALL)) {
            servers.addAll(config.servers());
        } else {
            for (String name : targets.split(",")) {
                SavedServer server = config.find(name);
                if (server == null) {
                    reply.accept(unknown(name));
                    return;
                }
                servers.add(server);
            }
        }
        if (servers.isEmpty()) {
            reply.accept(ChatLine.error("No saved servers. Use /sd server to see how to add one."));
            return;
        }
        String names = String.join(", ", servers.stream().map(SavedServer::name).toList());
        reply.accept(ChatLine.of(ChatLine.Color.GRAY, "[" + names + "] > " + line));
        for (SavedServer server : servers) log(server).add(ConsoleLog.Kind.COMMAND, line);
        boolean accepted = broadcast.run(List.copyOf(servers), line, new Broadcast.Answers() {
            @Override
            public void output(SavedServer server, String output) {
                answered(server, output, reply);
            }

            @Override
            public void failed(SavedServer server, String reason) {
                ConsoleService.this.failed(server, reason, reply);
            }
        });
        if (!accepted) reply.accept(TOO_MANY);
    }

    // --- shortcuts ----------------------------------------------------------------------------

    /** {@code /sd run <name> [servers]}: runs a saved command on the active server, or on {@code targets}. */
    public void runShortcut(String name, String targets, Consumer<ChatLine> reply) {
        String command = config.shortcuts().get(name);
        if (command == null) reply.accept(unknownShortcut(name));
        else if (targets == null) run(command, reply);
        else runOn(targets.strip(), command, reply);
    }

    public void addShortcut(String name, String command, Consumer<ChatLine> reply) {
        String line = command.strip();
        if (!SavedServer.isName(name)) {
            reply.accept(ChatLine.error("A shortcut name has 1 to 32 letters, digits or _ - . +"));
            return;
        }
        reportSaved(config.putShortcut(name, line), reply);
        reply.accept(ChatLine.info("/sd run " + name + " now runs: " + line));
    }

    public void removeShortcut(String name, Consumer<ChatLine> reply) {
        if (!config.shortcuts().containsKey(name)) {
            reply.accept(unknownShortcut(name));
            return;
        }
        reportSaved(config.removeShortcut(name), reply);
        reply.accept(ChatLine.info("Removed the shortcut " + name));
    }

    public List<ChatLine> listShortcuts() {
        Map<String, String> shortcuts = config.shortcuts();
        if (shortcuts.isEmpty()) return List.of(ChatLine.info("No shortcuts. Add one with /sd shortcut add <name> <command>"));
        List<ChatLine> lines = new ArrayList<>();
        lines.add(ChatLine.info("Shortcuts, for /sd run <name>:"));
        shortcuts.forEach((name, command) -> lines.add(ChatLine.of(ChatLine.Color.YELLOW, "  " + name).and(ChatLine.Color.GRAY, " - " + command)));
        return lines;
    }

    private static ChatLine unknownShortcut(String name) {
        return ChatLine.error("There is no shortcut called " + name + ". See /sd shortcut");
    }

    // --- completion ---------------------------------------------------------------------------

    /**
     * Proposals for the end of {@code input}. Completes with none if the server cannot be asked,
     * and for all but the newest of several waiting requests.
     */
    public CompletableFuture<Completion> complete(String input) {
        SavedServer server = config.active();
        if (server == null) return CompletableFuture.completedFuture(Completion.NONE);
        CompletableFuture<Completion> result = new CompletableFuture<>();
        int number = completions.incrementAndGet();
        submit(() -> {
            Completion completion = Completion.NONE;
            try {
                if (completions.get() == number) completion = completeNow(server, input);
            } finally {
                result.complete(completion);
            }
        }, rejected -> result.complete(Completion.NONE));
        return result;
    }

    private Completion completeNow(SavedServer server, String input) {
        long now = System.nanoTime();
        if (server.sameConsole(completionFailed) && now - completionFailedAt < COMPLETION_PAUSE_NANOS) return Completion.NONE;
        try {
            Link current = connected(server);
            if (current.completer == null || now - current.completerCreated > COMPLETION_AGE_NANOS) {
                current.completer = new HelpCompleter(current.connection, argumentValues);
                current.completerCreated = now;
            }
            return current.completer.complete(input);
        } catch (ConsoleException e) {
            disconnect();
            completionFailed = server;
            completionFailedAt = now;
            logger.warn("No command completion from {}: {}", server.name(), e.getMessage());
            return Completion.NONE;
        }
    }

    // --- live console -------------------------------------------------------------------------

    /** Whether the console of the active server can be followed, and is. */
    public enum Live {
        /** RCON has no live console. */
        UNSUPPORTED,
        OFF, CONNECTING, ON
    }

    /** {@code /sd server console}: shows the live console of the active server in chat, or no longer. */
    public synchronized void toggleStream(Consumer<ChatLine> output) {
        if (isStreaming()) {
            stream.setChat(null);
            if (!watching) stopStream();
            output.accept(ChatLine.info("Live console off"));
            return;
        }
        SavedServer server = config.active();
        if (server == null) {
            output.accept(ChatLine.error("No server selected"));
        } else if (server.endpoint() instanceof Endpoint.HungerBridge) {
            if (stream != null && !stream.isClosed()) stream.setChat(output);
            else follow(server, output);
        } else {
            output.accept(ChatLine.error("RCON cannot show the live console. Connect with HungerBridge for that."));
        }
    }

    /** Whether the live console is shown in chat. */
    private boolean isStreaming() {
        ConsoleStream current = stream;
        return current != null && !current.isClosed() && current.chat() != null;
    }

    /**
     * The console window is open, or no longer: follows the live console of the active server, if it
     * has one, and connects for the first command.
     */
    public synchronized void watch(boolean open) {
        watching = open;
        if (!open) {
            if (!isStreaming()) stopStream();
            return;
        }
        followActive();
        SavedServer server = config.active();
        if (server != null && !isConnected()) submit(() -> {
            try {
                connected(server);
            } catch (ConsoleException e) {
                log(server).add(ConsoleLog.Kind.FAILURE, "Connection failed: " + e.getMessage());
            }
        }, rejected -> {});
    }

    public Live live() {
        SavedServer server = config.active();
        if (server == null || !(server.endpoint() instanceof Endpoint.HungerBridge)) return Live.UNSUPPORTED;
        ConsoleStream current = stream;
        if (current == null || current.isClosed()) return Live.OFF;
        return current.isLive() ? Live.ON : Live.CONNECTING;
    }

    /** Leaves a server that is no longer the active one. The window goes on to the new one; chat does not. */
    private synchronized void followActive() {
        SavedServer active = config.active();
        // Closed: it was refused. Then try again.
        if (stream != null && (stream.isClosed() || !stream.server.sameConsole(active))) stopStream();
        if (watching && stream == null && active != null) follow(active, null);
    }

    private void follow(SavedServer server, Consumer<ChatLine> chat) {
        if (closed || !(server.endpoint() instanceof Endpoint.HungerBridge endpoint)) return;
        stream = new ConsoleStream(server, endpoint, CONNECT_TIMEOUT_MS, log(server), chat);
    }

    private synchronized void stopStream() {
        ConsoleStream current = stream;
        stream = null;
        if (current != null) current.close();
    }

    // --- status -------------------------------------------------------------------------------

    /** Whether commands to the active server can be sent right away. */
    public boolean isConnected() {
        Link current = link;
        return current != null && !current.connection.isClosed() && current.server.sameConsole(config.active());
    }

    /** {@code /sd server}: usage, connection status and the caller's chat mode. */
    public List<ChatLine> help(boolean consoleMode) {
        SavedServer server = config.active();
        boolean connected = isConnected();
        String status = server == null ? "No server selected"
                : (connected ? "Connected to " : "Not connected to ") + describe(server);
        return List.of(
                ChatLine.of(ChatLine.Color.GOLD, "--- Sidedoor ---"),
                // Ten lines in all, none too long for one: that is what chat shows without opening it.
                usage("/sd [command]", "console mode, or run one command"),
                usage("/ac [message]", "normal chat, or send one message"),
                usage("/sd on <servers> <command>", "for several: a,b or all"),
                usage("/sd run, /sd shortcut", "saved commands"),
                usage("/sd server add", "add an RCON or HungerBridge server"),
                usage("/sd server list, use, link, console", "and more"),
                usage("/sd settings", "open the settings"),
                ChatLine.of(ChatLine.Color.AQUA, "Status: ").and(connected ? ChatLine.Color.GREEN : ChatLine.Color.RED, status),
                ChatLine.of(ChatLine.Color.AQUA, "Mode: ")
                        .and(ChatLine.Color.WHITE, consoleMode ? "chat goes to the console" : "normal chat"));
    }

    private static ChatLine usage(String command, String description) {
        return ChatLine.of(ChatLine.Color.YELLOW, command).and(ChatLine.Color.GRAY, " - " + description);
    }

    /** {@code /sd server list} */
    public List<ChatLine> list() {
        List<SavedServer> servers = config.servers();
        if (servers.isEmpty()) return List.of(ChatLine.info("No saved servers. Use /sd server to see how to add one."));
        SavedServer active = config.active();
        List<ChatLine> lines = new ArrayList<>();
        lines.add(ChatLine.info("Saved servers:"));
        for (SavedServer server : servers) {
            boolean current = server.equals(active);
            lines.add(ChatLine.of(current ? ChatLine.Color.GREEN : ChatLine.Color.GRAY, (current ? "> " : "  ") + server.name())
                    .and(ChatLine.Color.GRAY, " - " + server.endpoint().type() + ", " + server.endpoint().address()
                            + (server.gameAddress().isEmpty() ? "" : ", for " + server.gameAddress())));
        }
        return lines;
    }

    private static String describe(SavedServer server) {
        return server.name() + " (" + server.endpoint().type() + ", " + server.endpoint().address() + ")";
    }

    /** Whether a typed command contains a password or token and must not be written to disk. */
    public static boolean containsSecret(String command) {
        return SECRET_COMMAND.matcher(command.strip()).find();
    }

    /** Stops for good. Never blocks: closing a connection aborts a request in progress. */
    public void close() {
        closed = true;
        worker.shutdownNow();
        broadcast.close();
        stopStream();
        disconnect();
    }

    // --- worker thread --------------------------------------------------------------------------

    private Link connected(SavedServer server) throws ConsoleException {
        Link current = link;
        return current != null && current.server.sameConsole(server) && current.connection.isUsable() ? current : connect(server);
    }

    private Link connect(SavedServer server) throws ConsoleException {
        disconnect();
        Link opened = new Link(server, server.endpoint().connect(CONNECT_TIMEOUT_MS, READ_TIMEOUT_MS));
        link = opened;
        completionFailed = null;
        if (closed) disconnect(); // close() ran while connecting
        return opened;
    }

    private void disconnect() {
        Link current = link;
        link = null;
        if (current != null) current.connection.close();
    }

    private void submit(Runnable task, Consumer<ChatLine> reply) {
        try {
            worker.execute(task);
        } catch (RejectedExecutionException e) {
            if (!closed) reply.accept(TOO_MANY);
        }
    }
}
