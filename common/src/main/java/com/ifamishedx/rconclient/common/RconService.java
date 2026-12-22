package com.ifamishedx.rconclient.common;

import org.slf4j.Logger;

import java.util.List;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

/**
 * Everything the {@code /rcon}, {@code /rc} and {@code /ac} commands do that does not depend
 * on the loader. Network I/O runs on one worker thread, so the game never waits for it and
 * commands reach the server in the order they were entered. Replies arrive on that thread;
 * loaders move them to the game thread where needed.
 */
public final class RconService {

    private static final int CONNECT_TIMEOUT_MS = 5_000;
    private static final int READ_TIMEOUT_MS = 10_000;
    private static final int MAX_QUEUED = 64;

    private final RconConfig config;
    private final Logger logger;
    private final ThreadPoolExecutor worker;
    private volatile RconConnection connection;
    private volatile boolean closed;

    public RconService(RconConfig config, Logger logger) {
        this.config = config;
        this.logger = logger;
        this.worker = new ThreadPoolExecutor(1, 1, 30, TimeUnit.SECONDS, new LinkedBlockingQueue<>(MAX_QUEUED), task -> {
            Thread thread = new Thread(task, "RCON Client");
            thread.setDaemon(true);
            return thread;
        });
        worker.allowCoreThreadTimeOut(true);
    }

    /** Connects in the background if parameters are saved; only the log tells the result. */
    public void autoConnect() {
        RconConfig.Target target = config.target();
        if (target == null) return;
        submit(() -> {
            try {
                connect(target);
                logger.info("Connected to RCON server {}", target.address());
            } catch (RconException e) {
                logger.warn("RCON auto-connect failed: {}. The next command tries again.", e.getMessage());
            }
        }, message -> {});
    }

    /** {@code /rcon parameter}: saves the parameters and connects with them. */
    public void configure(String host, int port, String password, Consumer<RconMessage> reply) {
        RconConfig.Target target = new RconConfig.Target(host, port, password);
        boolean saved = config.save(target);
        reply.accept(RconMessage.info("Connecting to " + target.address() + "..."));
        if (!saved) reply.accept(RconMessage.error("Could not save the parameters; they are lost on exit (see the log)"));
        submit(() -> {
            try {
                connect(target);
                reply.accept(RconMessage.success("Connected and authenticated successfully!"));
            } catch (RconException e) {
                reply.accept(RconMessage.error("Connection failed: " + e.getMessage()));
            }
        }, reply);
    }

    /** {@code /rc <command>} and chat in RCON mode: runs one command and replies with its output. */
    public void run(String command, Consumer<RconMessage> reply) {
        String line = command.strip();
        if (line.isEmpty()) return;
        if (config.target() == null) {
            reply.accept(RconMessage.error("Not configured. Use /rcon parameter <host> <port> <password> first."));
            return;
        }
        if (!RconConnection.fits(line)) {
            reply.accept(RconMessage.error("Not sent: the command is longer than RCON allows ("
                    + RconConnection.MAX_COMMAND_BYTES + " bytes)"));
            return;
        }
        reply.accept(RconMessage.muted("> " + line));
        submit(() -> {
            try {
                String output = connected().execute(line).stripTrailing();
                reply.accept(RconMessage.success(output.isEmpty() ? "(no response)" : output));
            } catch (RconException e) {
                disconnect();
                logger.warn("RCON command failed: {}", e.getMessage());
                reply.accept(RconMessage.error(e.getMessage()));
            }
        }, reply);
    }

    /** {@code /rcon}: usage, connection status and the caller's chat mode. */
    public List<RconMessage> help(boolean rconMode) {
        RconConfig.Target target = config.target();
        boolean connected = isConnected();
        String status = connected ? "Connected to " + target.address()
                : target != null ? "Disconnected (last: " + target.address() + ")" : "Not configured";
        return List.of(
                RconMessage.of(RconMessage.Color.GOLD, "--- RCON Client ---"),
                usage("/rcon parameter <host> <port> <password>", "set parameters & connect"),
                usage("/rc [command]", "RCON chat mode or one-off command"),
                usage("/ac [message]", "normal chat mode or one-off message"),
                RconMessage.of(RconMessage.Color.AQUA, "Status: ")
                        .and(connected ? RconMessage.Color.GREEN : RconMessage.Color.RED, status),
                RconMessage.of(RconMessage.Color.AQUA, "Mode: ")
                        .and(RconMessage.Color.WHITE, rconMode ? "RC (RCON Chat Mode)" : "AC (All Chat Mode)"));
    }

    private static RconMessage usage(String command, String description) {
        return RconMessage.of(RconMessage.Color.YELLOW, command).and(RconMessage.Color.GRAY, " - " + description);
    }

    public boolean isConnected() {
        RconConnection current = connection;
        return current != null && !current.isClosed() && config.target() != null;
    }

    /** Stops for good. Never blocks: closing the socket aborts a request in progress. */
    public void close() {
        closed = true;
        worker.shutdownNow();
        disconnect();
    }

    // --- worker thread --------------------------------------------------------------------------

    private RconConnection connected() throws RconException {
        RconConnection current = connection;
        if (current != null && current.isUsable()) return current;
        RconConfig.Target target = config.target();
        if (target == null) throw new RconException("Not configured");
        return connect(target);
    }

    private RconConnection connect(RconConfig.Target target) throws RconException {
        disconnect();
        RconConnection opened = RconConnection.open(target.host(), target.port(), target.password(),
                CONNECT_TIMEOUT_MS, READ_TIMEOUT_MS);
        connection = opened;
        if (closed) disconnect(); // close() ran while connecting
        return opened;
    }

    private void disconnect() {
        RconConnection current = connection;
        connection = null;
        if (current != null) current.close();
    }

    private void submit(Runnable task, Consumer<RconMessage> reply) {
        try {
            worker.execute(task);
        } catch (RejectedExecutionException e) {
            if (!closed) reply.accept(RconMessage.error("Not sent: too many commands are waiting for the server"));
        }
    }
}
