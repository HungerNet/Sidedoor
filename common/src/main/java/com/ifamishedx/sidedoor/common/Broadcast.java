package com.ifamishedx.sidedoor.common;

import org.slf4j.Logger;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

/**
 * Runs one command on several servers at the same time, each over a connection of its own that is
 * closed afterwards. The next command waits until all have answered, so every server gets them in
 * the order they were entered.
 */
final class Broadcast implements AutoCloseable {

    private final int connectTimeoutMs;
    private final int readTimeoutMs;
    private final Logger logger;
    private final ThreadPoolExecutor worker;
    private final Set<Connection> open = ConcurrentHashMap.newKeySet();
    private volatile boolean closed;

    Broadcast(int maxQueued, int connectTimeoutMs, int readTimeoutMs, Logger logger) {
        this.connectTimeoutMs = connectTimeoutMs;
        this.readTimeoutMs = readTimeoutMs;
        this.logger = logger;
        this.worker = new ThreadPoolExecutor(1, 1, 30, TimeUnit.SECONDS, new LinkedBlockingQueue<>(maxQueued),
                task -> Thread.ofPlatform().daemon().name("Sidedoor (several servers)").unstarted(task));
        worker.allowCoreThreadTimeOut(true);
    }

    /** {@code false} if too many commands are waiting already. */
    boolean run(List<SavedServer> servers, String command, Consumer<ChatLine> reply) {
        try {
            worker.execute(() -> runNow(servers, command, reply));
            return true;
        } catch (RejectedExecutionException e) {
            return closed;
        }
    }

    private void runNow(List<SavedServer> servers, String command, Consumer<ChatLine> reply) {
        List<Thread> threads = new ArrayList<>();
        for (SavedServer server : servers) {
            threads.add(Thread.ofVirtual().name("Sidedoor " + server.name()).start(() -> reply.accept(runOn(server, command))));
        }
        try {
            for (Thread thread : threads) thread.join();
        } catch (InterruptedException e) { // closing
            Thread.currentThread().interrupt();
        }
    }

    private ChatLine runOn(SavedServer server, String command) {
        Connection connection = null;
        try {
            connection = server.endpoint().connect(connectTimeoutMs, readTimeoutMs);
            open.add(connection);
            if (closed) connection.close(); // close() ran while connecting
            return ConsoleService.output(server, connection.execute(command));
        } catch (ConsoleException e) {
            logger.warn("Command on {} failed: {}", server.name(), e.getMessage());
            return ChatLine.from(server, ChatLine.Color.RED, e.getMessage());
        } finally {
            if (connection != null) {
                open.remove(connection);
                connection.close();
            }
        }
    }

    /** Never blocks. */
    @Override
    public void close() {
        closed = true;
        worker.shutdownNow();
        open.forEach(Connection::close);
    }
}
