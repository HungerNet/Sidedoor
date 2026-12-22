package com.ifamishedx.backchannel.common;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.io.IOException;
import java.net.ServerSocket;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

@Timeout(20)
class RconConnectionTest {

    private static RconConnection open(FakeRconServer server, String password) throws ConsoleException {
        return RconConnection.open("127.0.0.1", server.port(), password, 2_000, 1_000);
    }

    @Test
    void runsCommandsOverOneConnection() throws Exception {
        try (FakeRconServer server = new FakeRconServer(c -> "ran " + c);
             RconConnection connection = open(server, FakeRconServer.PASSWORD)) {
            assertEquals("ran list", connection.execute("list"));
            assertEquals("ran say h\u00e9llo \u4e16\u754c", connection.execute("say h\u00e9llo \u4e16\u754c"));
            assertEquals(1, server.connections());
        }
    }

    @Test
    void rejectsWrongPassword() throws Exception {
        try (FakeRconServer server = new FakeRconServer(c -> c)) {
            ConsoleException e = assertThrows(ConsoleException.class, () -> open(server, "nope"));
            assertEquals("Wrong RCON password", e.getMessage());
        }
    }

    /** Reading only the first part would also shift every later response by one. */
    @Test
    void joinsSplitResponsesAndStaysInSync() throws Exception {
        for (int length : new int[] {0, 1, 3999, 4000, 4095, 4096, 4097, 8192, 20_000}) {
            String output = "x".repeat(length);
            try (FakeRconServer server = new FakeRconServer(c -> c.equals("long") ? output : "short");
                 RconConnection connection = open(server, FakeRconServer.PASSWORD)) {
                assertEquals(output, connection.execute("long"), "length " + length);
                assertEquals("short", connection.execute("next"), "after length " + length);
                assertTrue(connection.isUsable(), "after length " + length);
            }
        }
    }

    /** The server counts characters, not bytes: such a part is far larger than 4096 bytes. */
    @Test
    void readsMultiByteParts() throws Exception {
        String output = "\u4e16\u00a7a".repeat(3_000);
        try (FakeRconServer server = new FakeRconServer(c -> output);
             RconConnection connection = open(server, FakeRconServer.PASSWORD)) {
            assertEquals(output, connection.execute("list"));
        }
    }

    @Test
    void longestCommandStillFitsTheServer() throws Exception {
        String longest = "x".repeat(RconConnection.MAX_COMMAND_BYTES);
        assertTrue(RconConnection.fits(longest));
        assertFalse(RconConnection.fits(longest + "x"));
        try (FakeRconServer server = new FakeRconServer(c -> "" + c.length());
             RconConnection connection = open(server, FakeRconServer.PASSWORD)) {
            assertEquals("" + longest.length(), connection.execute(longest));
        }
    }

    @Test
    void reportsUnansweredCommand() throws Exception {
        try (FakeRconServer server = new FakeRconServer(c -> null);
             RconConnection connection = open(server, FakeRconServer.PASSWORD)) {
            ConsoleException e = assertThrows(ConsoleException.class, () -> connection.execute("hang"));
            assertTrue(e.getMessage().contains("did not answer"), e.getMessage());
        }
    }

    @Test
    void noticesClosedConnection() throws Exception {
        try (FakeRconServer server = new FakeRconServer(c -> c);
             RconConnection connection = open(server, FakeRconServer.PASSWORD)) {
            assertTrue(connection.isUsable());
            server.dropClients();
            Thread.sleep(100);
            assertFalse(connection.isUsable());
        }
    }

    @Test
    void reportsRefusedConnection() throws IOException {
        int port;
        try (ServerSocket socket = new ServerSocket(0)) {
            port = socket.getLocalPort();
        }
        ConsoleException e = assertThrows(ConsoleException.class, () -> RconConnection.open("127.0.0.1", port, "x", 2_000, 1_000));
        assertTrue(e.getMessage().startsWith("Could not connect to 127.0.0.1:" + port), e.getMessage());
    }
}
