package com.ifamishedx.sidedoor.common;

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
class ConsoleServiceTest {

    @TempDir
    Path directory;
    private final BlockingQueue<String> replies = new LinkedBlockingQueue<>();
    private ConsoleService service;

    private ConsoleService service() {
        service = new ConsoleService(Config.load(directory, NOPLogger.NOP_LOGGER), NOPLogger.NOP_LOGGER, argument -> List.of());
        return service;
    }

    private void reply(ChatLine message) {
        replies.add(message.parts().get(0).color() + " " + message.parts().get(0).text());
    }

    private String next() throws InterruptedException {
        return replies.poll(10, TimeUnit.SECONDS);
    }

    private static SavedServer server(String name, FakeRconServer server) {
        return new SavedServer(name, new Endpoint.Rcon("127.0.0.1", server.port(), FakeRconServer.PASSWORD));
    }

    private void configured(FakeRconServer server) throws InterruptedException {
        service().add(server("test", server), this::reply);
        assertEquals("YELLOW [Sidedoor] Connecting to test (127.0.0.1:" + server.port() + ")...", next());
        assertEquals("GREEN [Sidedoor] Connected to test", next());
    }

    @AfterEach
    void close() {
        if (service != null) service.close();
    }

    @Test
    void refusesToRunWhenNotConfigured() throws Exception {
        service().run("list", this::reply);
        assertTrue(next().startsWith("RED [Sidedoor] No server selected"));
    }

    @Test
    void echoesCommandAndShowsOutput() throws Exception {
        try (FakeRconServer server = new FakeRconServer(c -> c.equals("quiet") ? "" : "There are 0 players\n")) {
            configured(server);
            assertTrue(service.isConnected());
            service.run(" list ", this::reply);
            assertEquals("GRAY [test] > list", next());
            assertEquals("GREEN [test] There are 0 players", next());
            service.run("quiet", this::reply);
            next();
            assertEquals("GREEN [test] (no response)", next());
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
            assertEquals("GREEN [test] last", next());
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
            assertEquals("GREEN [test] again", next());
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
        assertTrue(next().startsWith("RED [test] Could not connect"));
        assertFalse(service.isConnected());
    }

    @Test
    void refusesOverlongCommand() throws Exception {
        try (FakeRconServer server = new FakeRconServer(c -> c)) {
            configured(server);
            service.run("x".repeat(2_000), this::reply);
            next();
            assertTrue(next().startsWith("RED [test] Not sent"));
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

    /** A queued command goes to the server that was active when it was entered. */
    @Test
    void switchingServersDoesNotRedirectQueuedCommands() throws Exception {
        try (FakeRconServer first = new FakeRconServer(c -> { sleep(200); return c; });
             FakeRconServer second = new FakeRconServer(c -> c)) {
            configured(first);
            service.run("one", message -> {});
            service.run("two", message -> {});
            service.add(server("other", second), message -> {});
            service.run("three", this::reply);
            assertEquals("GRAY [other] > three", next());
            assertEquals("GREEN [other] three", next());
            assertEquals(List.of("one", "two"), first.commands);
            assertEquals(List.of("three"), second.commands);

            service.use("TEST", message -> {});
            service.run("four", this::reply);
            next();
            assertEquals("GREEN [test] four", next());
            service.remove("test", message -> {});
            service.run("five", this::reply);
            assertTrue(next().startsWith("RED [Sidedoor] No server selected"));
            assertEquals(List.of("other"), service.config().servers().stream().map(SavedServer::name).toList());
        }
    }

    @Test
    void completesFromHelpAndPausesAfterFailure() throws Exception {
        FakeRconServer server = new FakeRconServer(c -> c.equals("help") ? "/seed/say <message>/time (add|set)" : "Unknown command");
        configured(server);
        assertEquals(new Completion(0, List.of("seed", "say")), service.complete("s").get(10, TimeUnit.SECONDS));
        server.close();
        Thread.sleep(100);
        assertEquals(Completion.NONE, service.complete("s").get(10, TimeUnit.SECONDS));
        assertFalse(service.isConnected());
    }

    @Test
    void recognizesCommandsWithSecrets() {
        for (String secret : List.of("/bdc server add a rcon host 1 pw", "/bdc  server  add a hungerbridge http://x",
                "/rcon add a rcon host 1 pw", "/rcon parameter host 1 pw")) {
            assertTrue(ConsoleService.containsSecret(secret), secret);
        }
        for (String plain : List.of("/bdc", "/bdc server", "/bdc server use a", "/bdc server add", "/bdc add a b", "hello")) {
            assertFalse(ConsoleService.containsSecret(plain), plain);
        }
    }

    private static void sleep(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
