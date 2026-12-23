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

    private List<String> logged(String name) {
        return service.log(service.config().servers().stream().filter(server -> server.name().equals(name)).findFirst().orElseThrow())
                .since(0).stream().map(entry -> entry.kind() + " " + entry.text()).toList();
    }

    @Test
    void keepsALogPerServer() throws Exception {
        try (FakeRconServer server = new FakeRconServer(c -> "ran " + c)) {
            configured(server);
            service.config().put("other", new SavedServer("other", new Endpoint.Rcon("127.0.0.1", 1, "x")));
            service.run("list", this::reply);
            next();
            next();
            assertEquals(List.of("COMMAND list", "OUTPUT ran list"), logged("test"));
            while (service.isRunning()) Thread.sleep(10);
            assertEquals(List.of(), logged("other"));
            service.runOn("all", "seed", this::reply);
            while (logged("test").size() < 4 || logged("other").size() < 2) Thread.sleep(10);
            assertTrue(logged("test").containsAll(List.of("COMMAND seed", "OUTPUT ran seed")));
            assertEquals("COMMAND seed", logged("other").get(0));
            assertTrue(logged("other").get(1).startsWith("FAILURE Could not connect"));
        }
    }

    @Test
    void openWindowConnects() throws Exception {
        try (FakeRconServer server = new FakeRconServer(c -> "")) {
            service();
            service.config().put("test", server("test", server));
            service.config().setActive("test");
            assertFalse(service.isConnected());
            service.watch(true);
            while (!service.isConnected()) Thread.sleep(10);
            assertEquals(ConsoleService.Live.UNSUPPORTED, service.live());
            service.watch(false);
        }
    }

    @Test
    void logForgetsTheOldestEntries() {
        ConsoleLog log = new ConsoleLog();
        for (int i = 0; i < ConsoleLog.MAX_ENTRIES + 5; i++) log.add(ConsoleLog.Kind.OUTPUT, "line " + i);
        assertEquals(5, log.first());
        assertEquals(ConsoleLog.MAX_ENTRIES, log.since(0).size());
        assertEquals(List.of("line 2004"), log.since(2004).stream().map(ConsoleLog.Entry::text).toList());
        log.clear();
        assertEquals(2005, log.first());
        log.add(ConsoleLog.Kind.OUTPUT, "a\tb\r\n");
        assertEquals("a    b", log.since(2005).get(0).text());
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
    void joiningPicksTheLinkedServer() throws Exception {
        try (FakeRconServer one = new FakeRconServer(c -> "one"); FakeRconServer two = new FakeRconServer(c -> "two")) {
            configured(one);
            service.config().put(null, server("other", two));
            service.link("other", "play.example.com", this::reply);
            assertEquals("YELLOW [Sidedoor] Joining play.example.com now picks other", next());
            assertTrue(service.isConnected(), "linking does not drop the connection");

            service.joined("elsewhere.example.com", this::reply);
            service.joined("Play.Example.com:25565", this::reply);
            assertEquals("YELLOW [Sidedoor] Console commands now go to other", next());
            service.run("list", this::reply);
            assertEquals("GRAY [other] > list", next());
            assertEquals("GREEN [other] two", next());
            service.joined("play.example.com", this::reply); // in use already: says nothing
            service.link("other", "", this::reply);
            assertEquals("YELLOW [Sidedoor] other is no longer picked automatically", next());

            service.link("other", "play.example.com", this::reply);
            next();
            service.add(server("other", one), this::reply);
            assertEquals("play.example.com", service.config().find("other").gameAddress(), "adding it again keeps the link");
        }
    }

    @Test
    void runsOnSeveralServersInOrder() throws Exception {
        try (FakeRconServer one = new FakeRconServer(c -> { sleep(c.equals("first") ? 200 : 0); return "1 " + c; });
             FakeRconServer two = new FakeRconServer(c -> "2 " + c)) {
            configured(one);
            service.config().put(null, server("two", two));
            service.config().put(null, new SavedServer("down", new Endpoint.Rcon("127.0.0.1", 1, "x")));

            service.runOn("two,TEST,two", "first", this::reply);
            service.runOn("test,two", "second", this::reply);
            assertEquals("GRAY [two, test] > first", next());
            assertEquals("GRAY [test, two] > second", next());
            assertEquals("GREEN [two] 2 first", next());
            assertEquals("GREEN [test] 1 first", next());
            assertEquals(java.util.Set.of("GREEN [two] 2 second", "GREEN [test] 1 second"), java.util.Set.of(next(), next()));

            service.runOn("all", "x", this::reply);
            assertEquals("GRAY [test, two, down] > x", next());
            List<String> answers = List.of(next(), next(), next());
            assertTrue(answers.contains("GREEN [test] 1 x") && answers.contains("GREEN [two] 2 x"), answers.toString());
            assertTrue(answers.stream().anyMatch(line -> line.startsWith("RED [down] ")), answers.toString());

            service.runOn("two,nobody", "stop", this::reply);
            assertTrue(next().startsWith("RED [Sidedoor] There is no server called nobody"));
            service.runOn("two", "last", this::reply);
            next();
            assertEquals("GREEN [two] 2 last", next());
            assertEquals(List.of("first", "second", "x", "last"), two.commands, "a wrong name runs on none");
            assertTrue(service.isConnected(), "the server in use stays connected");
        }
    }

    @Test
    void runsShortcuts() throws Exception {
        try (FakeRconServer server = new FakeRconServer(c -> "ran " + c)) {
            configured(server);
            service.addShortcut("warn", " say restart soon ", this::reply);
            assertEquals("YELLOW [Sidedoor] /sd run warn now runs: say restart soon", next());
            service.runShortcut("WARN", null, this::reply);
            assertEquals("GRAY [test] > say restart soon", next());
            assertEquals("GREEN [test] ran say restart soon", next());
            service.runShortcut("warn", "all", this::reply);
            next();
            assertEquals("GREEN [test] ran say restart soon", next());
            service.addShortcut("two words", "x", this::reply);
            assertTrue(next().startsWith("RED [Sidedoor] A shortcut name has"));
            service.removeShortcut("warn", this::reply);
            next();
            service.runShortcut("warn", null, this::reply);
            assertTrue(next().startsWith("RED [Sidedoor] There is no shortcut called warn"));
        }
    }

    @Test
    void recognizesCommandsWithSecrets() {
        for (String secret : List.of("/sd server add a rcon host 1 pw", "/sd  server  add a hungerbridge http://x",
                "/bdc server add a rcon host 1 pw", "/rcon add a rcon host 1 pw", "/rcon parameter host 1 pw")) {
            assertTrue(ConsoleService.containsSecret(secret), secret);
        }
        for (String plain : List.of("/sd", "/sd server", "/sd server use a", "/sd server add", "/sd add a b", "hello")) {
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
