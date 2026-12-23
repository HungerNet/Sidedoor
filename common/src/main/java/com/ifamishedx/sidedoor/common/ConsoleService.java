package com.ifamishedx.sidedoor.common;

import org.slf4j.Logger;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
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
 * one worker thread, so the game never waits for it and commands reach the server in the order
 * they were entered. Replies may arrive on any thread; the client moves them to the game's.
 */
public final class ConsoleService {

    private static final int CONNECT_TIMEOUT_MS = 5_000;
    private static final int READ_TIMEOUT_MS = 10_000;
    private static final int MAX_QUEUED = 64;
    /** Also those of older versions: someone may still type them out of habit. */
    private static final Pattern SECRET_COMMAND = Pattern.compile("^/(bdc\\s+server\\s+add|rcon\\s+(add|parameter))\\s+\\S");
    /** How long completion rests after a failure, so typing does not hammer a server that is down. */
    private static final long COMPLETION_PAUSE_NANOS = TimeUnit.SECONDS.toNanos(30);
    /** Commands can change while connected (a reload), so what completion learned expires. */
    private static final long COMPLETION_AGE_NANOS = TimeUnit.MINUTES.toNanos(5);

    private final Config config;
    private final Logger logger;
    private final Function<String, List<String>> argumentValues;
    private final ThreadPoolExecutor worker;
    private final AtomicInteger completions = new AtomicInteger();
    private volatile Link link;
    private volatile ConsoleStream stream;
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

    /** Saves {@code server}, replacing one of the same name, and switches to it. */
    public void add(SavedServer server, Consumer<ChatLine> reply) {
        reportSaved(config.put(null, server), reply);
        use(server.name(), reply);
    }

    /** Redeems a HungerBridge pickup link, then {@link #add}s the server. */
    public void pair(String name, String link, Consumer<ChatLine> reply) {
        reply.accept(ChatLine.info("Fetching the token..."));
        submit(() -> {
            try {
                Endpoint endpoint = HungerBridgeConnection.pair(link, CONNECT_TIMEOUT_MS, READ_TIMEOUT_MS);
                add(new SavedServer(name, endpoint), reply);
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
                reply.accept(ChatLine.error("Connection failed: " + e.getMessage()));
            }
        }, reply);
    }

    public void remove(String name, Consumer<ChatLine> reply) {
        SavedServer server = config.find(name);
        if (server == null) {
            reply.accept(unknown(name));
            return;
        }
        reportSaved(config.remove(server.name()), reply);
        serversChanged();
        reply.accept(ChatLine.info("Removed " + server.name()));
    }

    /** Call after changing the servers in {@link #config()}: drops what no longer belongs to the active one. */
    public void serversChanged() {
        SavedServer active = config.active();
        ConsoleStream running = stream;
        if (running != null && !running.server.equals(active)) stopStream();
        Link current = link;
        if (current != null && !current.server.equals(active)) submit(() -> {
            Link now = link;
            if (now != null && !now.server.equals(config.active())) disconnect();
        }, message -> {});
    }

    private static ChatLine unknown(String name) {
        return ChatLine.error("There is no server called " + name + ". See /bdc server list");
    }

    private static void reportSaved(boolean saved, Consumer<ChatLine> reply) {
        if (!saved) reply.accept(ChatLine.error("Could not save the change; it is lost on exit (see the log)"));
    }

    // --- commands -----------------------------------------------------------------------------

    /** {@code /bdc <command>} and chat in console mode: runs one command and replies with its output. */
    public void run(String command, Consumer<ChatLine> reply) {
        String line = command.strip();
        if (line.isEmpty()) return;
        // Decided now, not when the worker gets to it: the player may switch servers in between.
        SavedServer server = config.active();
        if (server == null) {
            reply.accept(ChatLine.error("No server selected. Use /bdc server to see how to add one."));
            return;
        }
        reply.accept(ChatLine.from(server, ChatLine.Color.GRAY, "> " + line));
        submit(() -> {
            try {
                String output = connected(server).connection.execute(line).stripTrailing();
                reply.accept(ChatLine.from(server, ChatLine.Color.GREEN, output.isEmpty() ? "(no response)" : output));
            } catch (ConsoleException e) {
                disconnect();
                logger.warn("Command on {} failed: {}", server.name(), e.getMessage());
                reply.accept(ChatLine.from(server, ChatLine.Color.RED, e.getMessage()));
            }
        }, reply);
    }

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
        if (server.equals(completionFailed) && now - completionFailedAt < COMPLETION_PAUSE_NANOS) return Completion.NONE;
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

    /** {@code /bdc server console}: turns the live console of the active server on or off. */
    public synchronized void toggleStream(Consumer<ChatLine> output) {
        if (isStreaming()) {
            stopStream();
            output.accept(ChatLine.info("Live console off"));
            return;
        }
        SavedServer server = config.active();
        if (server == null) {
            output.accept(ChatLine.error("No server selected"));
        } else if (server.endpoint() instanceof Endpoint.HungerBridge endpoint) {
            if (!closed) stream = new ConsoleStream(server, endpoint, CONNECT_TIMEOUT_MS, output);
        } else {
            output.accept(ChatLine.error("RCON cannot show the live console. Connect with HungerBridge for that."));
        }
    }

    public boolean isStreaming() {
        ConsoleStream current = stream;
        return current != null && !current.isClosed();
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
        return current != null && !current.connection.isClosed() && current.server.equals(config.active());
    }

    /** {@code /bdc server}: usage, connection status and the caller's chat mode. */
    public List<ChatLine> help(boolean consoleMode) {
        SavedServer server = config.active();
        boolean connected = isConnected();
        String status = server == null ? "No server selected"
                : (connected ? "Connected to " : "Not connected to ") + describe(server);
        return List.of(
                ChatLine.of(ChatLine.Color.GOLD, "--- Sidedoor ---"),
                usage("/bdc [command]", "console chat mode, or run one command"),
                usage("/ac [message]", "normal chat mode, or send one message"),
                usage("/bdc server list", "saved servers"),
                usage("/bdc server use <name>", "switch to a saved server"),
                usage("/bdc server add <name> rcon <host> <port> <password>", "add an RCON server"),
                usage("/bdc server add <name> hungerbridge <pickup link>", "add a HungerBridge server"),
                usage("/bdc server remove <name>", "forget a server"),
                usage("/bdc server console", "live console on or off (HungerBridge)"),
                usage("/bdc settings", "open the settings"),
                ChatLine.of(ChatLine.Color.AQUA, "Status: ").and(connected ? ChatLine.Color.GREEN : ChatLine.Color.RED, status),
                ChatLine.of(ChatLine.Color.AQUA, "Mode: ")
                        .and(ChatLine.Color.WHITE, consoleMode ? "chat goes to the console" : "normal chat"));
    }

    private static ChatLine usage(String command, String description) {
        return ChatLine.of(ChatLine.Color.YELLOW, command).and(ChatLine.Color.GRAY, " - " + description);
    }

    /** {@code /bdc server list} */
    public List<ChatLine> list() {
        List<SavedServer> servers = config.servers();
        if (servers.isEmpty()) return List.of(ChatLine.info("No saved servers. Use /bdc server to see how to add one."));
        SavedServer active = config.active();
        List<ChatLine> lines = new ArrayList<>();
        lines.add(ChatLine.info("Saved servers:"));
        for (SavedServer server : servers) {
            boolean current = server.equals(active);
            lines.add(ChatLine.of(current ? ChatLine.Color.GREEN : ChatLine.Color.GRAY, (current ? "> " : "  ") + server.name())
                    .and(ChatLine.Color.GRAY, " - " + server.endpoint().type() + ", " + server.endpoint().address()));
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
        stopStream();
        disconnect();
    }

    // --- worker thread --------------------------------------------------------------------------

    private Link connected(SavedServer server) throws ConsoleException {
        Link current = link;
        return current != null && current.server.equals(server) && current.connection.isUsable() ? current : connect(server);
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
            if (!closed) reply.accept(ChatLine.error("Not sent: too many commands are waiting for the server"));
        }
    }
}
