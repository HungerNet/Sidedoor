package com.ifamishedx.sidedoor.common;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.io.IOException;
import java.io.InputStreamReader;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

@Timeout(30)
class HungerBridgeTest {

    private static final String SECRET = "00112233445566778899aabbccddeeff".repeat(2);

    private final ExecutorService executor = Executors.newCachedThreadPool();
    private final List<String> requests = new CopyOnWriteArrayList<>();
    private final BlockingQueue<String> shown = new LinkedBlockingQueue<>();
    private HttpServer http;
    private Endpoint.HungerBridge endpoint;
    private volatile Handler handler;

    private interface Handler {
        void handle(HttpExchange exchange, String request) throws Exception;
    }

    @BeforeEach
    void start() throws IOException {
        http = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        http.setExecutor(executor);
        http.createContext("/", exchange -> {
            String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            String request = exchange.getRequestMethod() + " " + exchange.getRequestURI() + (body.isEmpty() ? "" : " " + body);
            requests.add(request);
            exchange.getResponseHeaders().add("X-HungerBridge-Protocol", "2");
            var headers = exchange.getRequestHeaders();
            if (!request.startsWith("GET /pickup/")) {
                assertEquals("me", headers.getFirst("X-Auth-Id"));
                assertEquals(HungerBridgeConnection.sign(SECRET, exchange.getRequestMethod(), exchange.getRequestURI().getPath(),
                        headers.getFirst("X-Auth-Timestamp"), headers.getFirst("X-Auth-Nonce"), body), headers.getFirst("X-Auth-Signature"));
            }
            try (exchange) {
                if (request.equals("GET /auth/check")) answer(exchange, 200, "{\"ok\":true}");
                else handler.handle(exchange, request);
            } catch (Exception ignored) {
                // the test closed the connection
            }
        });
        http.start();
        endpoint = new Endpoint.HungerBridge("http://127.0.0.1:" + http.getAddress().getPort(), "me", SECRET);
    }

    @AfterEach
    void stop() {
        http.stop(0);
        executor.shutdownNow();
    }

    private static void answer(HttpExchange exchange, int status, String json) throws IOException {
        byte[] bytes = json.getBytes(StandardCharsets.UTF_8);
        exchange.sendResponseHeaders(status, bytes.length);
        exchange.getResponseBody().write(bytes);
    }

    private Connection open() throws ConsoleException {
        return endpoint.connect(2_000, 2_000);
    }

    /** The vectors HungerBridge itself is tested with. */
    @Test
    void signsLikeHungerBridge() throws Exception {
        JsonObject vectors;
        try (var in = new InputStreamReader(getClass().getResourceAsStream("/protocol-vectors.json"), StandardCharsets.UTF_8)) {
            vectors = JsonParser.parseReader(in).getAsJsonObject();
        }
        int tested = 0;
        for (JsonElement element : vectors.getAsJsonArray("canonical_json")) {
            JsonObject vector = element.getAsJsonObject();
            // numbers other than integers cannot occur in this client's requests
            if (vector.get("name").getAsString().matches(".*(number|float|int).*")) continue;
            assertEquals(vector.get("canonical").getAsString(), HungerBridgeConnection.canonical(JsonParser.parseString(vector.get("input").getAsString())),
                    vector.get("name").getAsString());
            tested++;
        }
        JsonObject signatures = vectors.getAsJsonObject("signatures");
        for (JsonElement element : signatures.getAsJsonArray("cases")) {
            JsonObject vector = element.getAsJsonObject();
            String[] lines = vector.get("string_to_sign").getAsString().split("\n", 5);
            assertEquals(vector.get("signature").getAsString(),
                    HungerBridgeConnection.sign(signatures.get("secret_hex").getAsString(), lines[0], lines[1], lines[2], lines[3], lines[4]));
            tested++;
        }
        assertTrue(tested > 8, "only " + tested + " vectors");
    }

    @Test
    void runsCommandsAndListsPlayers() throws Exception {
        handler = (exchange, request) -> answer(exchange, 200, request.startsWith("GET")
                ? "{\"ok\":true,\"count\":1,\"players\":[\"Alex\"]}" : "{\"ok\":true,\"output\":[\"one\",\"two\"]}");
        try (Connection connection = open()) {
            assertEquals("one\ntwo", connection.execute("say h\u00e9 \"x\""));
            assertEquals(List.of("Alex"), connection.players());
        }
        assertEquals("POST /server/run {\"command\":\"say h\\u00e9 \\\"x\\\"\",\"show_console\":false}", requests.get(1));
    }

    @Test
    void repeatsOnlyThrottledRequests() throws Exception {
        handler = (exchange, request) -> {
            if (requests.size() == 2) {
                exchange.getResponseHeaders().add("Retry-After", "1");
                answer(exchange, 429, "{\"ok\":false,\"error\":\"rate_limited\"}");
            } else if (requests.size() == 3) {
                answer(exchange, 200, "{\"ok\":true,\"output\":[\"done\"]}");
            } else {
                answer(exchange, 504, "{\"ok\":false,\"error\":\"command_timeout\"}");
            }
        };
        try (Connection connection = open()) {
            assertEquals("done", connection.execute("stop"));
            assertTrue(assertThrows(ConsoleException.class, () -> connection.execute("stop")).getMessage().contains("may still run"));
            assertEquals(4, requests.size());
        }
    }

    @Test
    void explainsFailures() throws Exception {
        handler = (exchange, request) -> answer(exchange, 403, "{\"ok\":false,\"error\":\"forbidden\",\"message\":\"server.run\"}");
        try (Connection connection = open()) {
            assertEquals("This token is not allowed to do that (server.run)",
                    assertThrows(ConsoleException.class, () -> connection.execute("stop")).getMessage());
            handler = (exchange, request) -> Thread.sleep(20_000);
            assertTrue(assertThrows(ConsoleException.class, () -> connection.execute("stop")).getMessage()
                    .endsWith("did not answer in time; the command may still have run"));
        }
        http.stop(0);
        assertTrue(assertThrows(ConsoleException.class, this::open).getMessage().startsWith("Could not connect to http://127.0.0.1:"));
    }

    @Test
    void refusesOtherServersAndProtocols() throws Exception {
        for (String protocol : new String[] {null, "1"}) {
            HttpServer other = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
            other.createContext("/", exchange -> {
                if (protocol != null) exchange.getResponseHeaders().add("X-HungerBridge-Protocol", protocol);
                answer(exchange, 200, "<html>");
                exchange.close();
            });
            other.start();
            try {
                Endpoint wrong = new Endpoint.HungerBridge("http://127.0.0.1:" + other.getAddress().getPort(), "me", SECRET);
                assertTrue(assertThrows(ConsoleException.class, () -> wrong.connect(2_000, 2_000)).getMessage()
                        .contains(protocol == null ? "no HungerBridge" : "protocol 1"));
            } finally {
                other.stop(0);
            }
        }
    }

    @Test
    void redeemsPickupLinks() throws Exception {
        handler = (exchange, request) -> {
            if (requests.size() == 1) answer(exchange, 200, "{\"ok\":true,\"token_id\":\"me\",\"token_secret\":\"" + SECRET + "\"}");
            else answer(exchange, 404, "{\"ok\":false,\"error\":\"not_found\"}");
        };
        String link = endpoint.url() + "/pickup/123e4567-e89b-12d3-a456-426614174000?passkey=abc";
        assertEquals(endpoint, HungerBridgeConnection.pair(link, 2_000, 2_000));
        assertEquals("GET /pickup/123e4567-e89b-12d3-a456-426614174000?passkey=abc", requests.get(0));
        assertTrue(assertThrows(ConsoleException.class, () -> HungerBridgeConnection.pair(link, 2_000, 2_000)).getMessage().contains("already used"));
        assertThrows(ConsoleException.class, () -> HungerBridgeConnection.pair(endpoint.url(), 2_000, 2_000));
        assertFalse(HungerBridgeConnection.isPickupLink("not a link"));
    }

    @Test
    void closeAbortsARunningCommand() throws Exception {
        handler = (exchange, request) -> Thread.sleep(20_000);
        Connection connection = open();
        var running = executor.submit(() -> assertThrows(ConsoleException.class, () -> connection.execute("stop")));
        while (requests.size() < 2) Thread.sleep(10);
        long start = System.nanoTime();
        connection.close();
        running.get(1, TimeUnit.SECONDS);
        assertTrue(System.nanoTime() - start < 1_000_000_000L);
    }

    // --- live console -------------------------------------------------------------------------

    private static String event(int seq, String level, String line) {
        return "id: e1." + seq + "\nevent: log\ndata: {\"seq\":" + seq + ",\"level\":\"" + level + "\",\"line\":\"" + line + "\"}\n\n";
    }

    private static final String READY = "event: ready\ndata: {\"epoch\":\"e1\",\"seq\":4,\"replayed\":0,\"gap\":false}\n\n";

    private String next() throws InterruptedException {
        return shown.poll(10, TimeUnit.SECONDS);
    }

    private final ConsoleLog log = new ConsoleLog();

    private ConsoleStream stream() {
        return new ConsoleStream(new SavedServer("lobby", endpoint), endpoint, 2_000, log,
                line -> shown.add(line.parts().get(0).color() + " " + line.parts().get(0).text()));
    }

    @Test
    void streamsAndResumesTheLiveConsole() throws Exception {
        List<String> resumed = new CopyOnWriteArrayList<>();
        handler = (exchange, request) -> {
            resumed.add(String.valueOf(exchange.getRequestHeaders().getFirst("Last-Event-ID")));
            exchange.getResponseHeaders().add("Content-Type", "text/event-stream");
            exchange.sendResponseHeaders(200, 0);
            var out = exchange.getResponseBody();
            String text = resumed.size() == 1 ? "retry: 2000\n\n" + READY + ": keepalive\n\n" + event(5, "INFO", "joined") + event(6, "WARN", "slow")
                    : event(7, "ERROR", "broken") + READY;
            out.write(text.getBytes(StandardCharsets.UTF_8));
            out.flush();
            Thread.sleep(resumed.size() == 1 ? 300 : 20_000);
        };
        try (ConsoleStream stream = stream()) {
            assertEquals("YELLOW [lobby] Live console on", next());
            assertEquals("GRAY [lobby] joined", next());
            assertEquals("YELLOW [lobby] slow", next());
            assertEquals("RED [lobby] Live console interrupted; reconnecting...", next());
            assertEquals("RED [lobby] broken", next());
            assertEquals("YELLOW [lobby] Live console is back", next());
            assertEquals(List.of("null", "e1.6"), resumed);
            assertFalse(stream.isClosed());
        }
        assertEquals(null, shown.poll(300, TimeUnit.MILLISECONDS), "silent after close");
    }

    @Test
    void writesTheLiveConsoleToTheLog() throws Exception {
        handler = (exchange, request) -> {
            exchange.sendResponseHeaders(200, 0);
            String older = "id: e1.3\nevent: log\ndata: {\"seq\":3,\"time\":1000,\"level\":\"INFO\",\"logger\":\"net.minecraft.Foo\","
                    + "\"message\":\"Done\",\"line\":\"[10:00:00] [Server thread/INFO]: Done\"}\n\n";
            String plugin = "id: e1.4\nevent: log\ndata: {\"seq\":4,\"time\":2000,\"level\":\"WARN\",\"logger\":\"org.example.Shop\","
                    + "\"message\":\"Empty\",\"line\":\"[10:00:01] [Server thread/WARN]: [org.example.Shop] Empty\"}\n\n";
            String text = requests.size() == 1 ? older + plugin + READY + event(5, "ERROR", "broken") : READY + event(6, "INFO", "later");
            exchange.getResponseBody().write(text.getBytes(StandardCharsets.UTF_8));
            exchange.getResponseBody().flush();
            Thread.sleep(20_000);
        };
        try (ConsoleStream stream = stream()) {
            assertEquals("YELLOW [lobby] Live console on", next(), "older lines are not shown in chat");
            assertEquals("RED [lobby] broken", next());
            assertTrue(stream.isLive());
        }
        assertEquals("GET /server/stream?history=200", requests.get(0));
        List<ConsoleLog.Entry> entries = log.since(0);
        assertEquals(new ConsoleLog.Entry(0, 1000, ConsoleLog.Kind.INFO, "", "Done"), entries.get(0));
        assertEquals(new ConsoleLog.Entry(1, 2000, ConsoleLog.Kind.WARN, "Shop", "Empty"), entries.get(1));
        assertEquals(ConsoleLog.Kind.ERROR, entries.get(2).kind());

        try (ConsoleStream again = stream()) { // continues instead of repeating the older lines
            assertEquals("YELLOW [lobby] Live console on", next());
            assertEquals("GRAY [lobby] later", next());
        }
        assertEquals("GET /server/stream", requests.get(1));
        assertEquals(4, log.since(0).size());
    }

    /** Answers like a proxy in front of a server that isn't there: without HungerBridge's header. */
    private static void refuse(HttpExchange exchange, int status) throws IOException {
        exchange.getResponseHeaders().remove("X-HungerBridge-Protocol");
        answer(exchange, status, "<html>Bad Gateway</html>");
    }

    @Test
    void waitsWhileAProxyAnswersForARestartingServer() throws Exception {
        handler = (exchange, request) -> {
            int number = requests.size();
            if (number == 2) refuse(exchange, 502);
            if (number == 3) refuse(exchange, 429);
            if (number == 2 || number == 3) return;
            exchange.sendResponseHeaders(200, 0);
            exchange.getResponseBody().write(READY.getBytes(StandardCharsets.UTF_8));
            exchange.getResponseBody().flush();
            Thread.sleep(number == 1 ? 100 : 20_000);
        };
        try (ConsoleStream stream = stream()) {
            assertEquals("YELLOW [lobby] Live console on", next());
            assertEquals("RED [lobby] Live console interrupted; reconnecting...", next());
            assertEquals("YELLOW [lobby] Live console is back", next());
            assertEquals(4, requests.size());
            assertFalse(stream.isClosed());
        }
    }

    @Test
    void saysSoWhenOnlyAProxyAnswers() throws Exception {
        handler = (exchange, request) -> refuse(exchange, 502);
        try (ConsoleStream stream = stream()) {
            assertEquals("RED [lobby] Live console off: There is no HungerBridge at this address", next());
        }
    }

    @Test
    void skipsLinesOfABusyConsole() throws Exception {
        handler = (exchange, request) -> {
            exchange.sendResponseHeaders(200, 0);
            StringBuilder text = new StringBuilder(READY);
            for (int i = 5; i < 505; i++) text.append(event(i, "INFO", "line"));
            exchange.getResponseBody().write(text.toString().getBytes(StandardCharsets.UTF_8));
            exchange.getResponseBody().flush();
            Thread.sleep(1_500);
            exchange.getResponseBody().write(event(505, "INFO", "last").getBytes(StandardCharsets.UTF_8));
            exchange.getResponseBody().flush();
            Thread.sleep(20_000);
        };
        try (ConsoleStream stream = stream()) {
            int lines = 0;
            String line;
            while (!(line = next()).endsWith("last")) lines++;
            assertTrue(lines < 60, lines + " lines");
        }
    }

    @Test
    void doesNotRetryARefusedLiveConsole() throws Exception {
        handler = (exchange, request) -> answer(exchange, 403, "{\"ok\":false,\"error\":\"forbidden\"}");
        try (ConsoleStream stream = stream()) {
            assertEquals("RED [lobby] Live console off: This token is not allowed to do that", next());
            assertTrue(stream.isClosed());
            assertEquals(1, requests.size());
        }
    }
}
