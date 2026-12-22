package com.ifamishedx.rconclient.common;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;
import org.slf4j.helpers.NOPLogger;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

@Timeout(20)
class RconServiceTest {

    @TempDir
    Path directory;
    private final BlockingQueue<String> replies = new LinkedBlockingQueue<>();
    private RconService service;

    private RconService service() {
        service = new RconService(RconConfig.load(directory, NOPLogger.NOP_LOGGER), NOPLogger.NOP_LOGGER);
        return service;
    }

    private void reply(RconMessage message) {
        replies.add(message.parts().get(0).color() + " " + message.parts().get(0).text());
    }

    private String next() throws InterruptedException {
        return replies.poll(10, TimeUnit.SECONDS);
    }

    private void configured(FakeRconServer server) throws InterruptedException {
        service().configure("127.0.0.1", server.port(), FakeRconServer.PASSWORD, this::reply);
        assertEquals("YELLOW [RCON] Connecting to 127.0.0.1:" + server.port() + "...", next());
        assertEquals("GREEN [RCON] Connected and authenticated successfully!", next());
    }

    @AfterEach
    void close() {
        service.close();
    }

    @Test
    void refusesToRunWhenNotConfigured() throws Exception {
        service().run("list", this::reply);
        assertTrue(next().startsWith("RED [RCON] Not configured"));
    }

    @Test
    void echoesCommandAndShowsOutput() throws Exception {
        try (FakeRconServer server = new FakeRconServer(c -> c.equals("quiet") ? "" : "There are 0 players\n")) {
            configured(server);
            assertTrue(service.isConnected());
            service.run(" list ", this::reply);
            assertEquals("GRAY [RCON] > list", next());
            assertEquals("GREEN [RCON] There are 0 players", next());
            service.run("quiet", this::reply);
            next();
            assertEquals("GREEN [RCON] (no response)", next());
        }
    }

    @Test
    void keepsCommandOrder() throws Exception {
        try (FakeRconServer server = new FakeRconServer(c -> c)) {
            configured(server);
            List<String> expected = new ArrayList<>();
            for (int i = 0; i < 40; i++) {
                expected.add("command " + i);
                service.run("command " + i, message -> {});
            }
            service.run("last", this::reply);
            next();
            assertEquals("GREEN [RCON] last", next());
            assertEquals(expected, server.commands.subList(0, 40));
        }
    }

    @Test
    void reconnectsAfterServerRestartWithoutRepeatingCommands() throws Exception {
        try (FakeRconServer server = new FakeRconServer(c -> c)) {
            configured(server);
            server.dropClients();
            Thread.sleep(100);
            service.run("again", this::reply);
            next();
            assertEquals("GREEN [RCON] again", next());
            assertEquals(List.of("again"), server.commands);
            assertEquals(2, server.connections());
        }
    }

    @Test
    void reportsFailureInsteadOfEmptyResponse() throws Exception {
        FakeRconServer server = new FakeRconServer(c -> c);
        configured(server);
        server.close();
        Thread.sleep(100);
        service.run("list", this::reply);
        next();
        assertTrue(next().startsWith("RED [RCON] Could not connect"));
        assertFalse(service.isConnected());
    }

    @Test
    void refusesOverlongCommand() throws Exception {
        try (FakeRconServer server = new FakeRconServer(c -> c)) {
            configured(server);
            service.run("x".repeat(2_000), this::reply);
            assertTrue(next().startsWith("RED [RCON] Not sent"));
            assertTrue(server.commands.isEmpty());
        }
    }

    @Test
    void closeDoesNotWaitForRunningCommand() throws Exception {
        try (FakeRconServer server = new FakeRconServer(c -> null)) {
            configured(server);
            service.run("hang", this::reply);
            while (server.commands.isEmpty()) Thread.sleep(10);
            long start = System.nanoTime();
            service.close();
            assertTrue(System.nanoTime() - start < 1_000_000_000L);
        }
    }
}
