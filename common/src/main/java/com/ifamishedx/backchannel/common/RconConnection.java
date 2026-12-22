package com.ifamishedx.backchannel.common;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.net.UnknownHostException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;

/**
 * One authenticated connection speaking the Source RCON protocol, as implemented by
 * Minecraft servers. Not thread-safe except for {@link #close()}; {@link ConsoleService} runs
 * everything else on its single worker thread.
 *
 * <p>Packet format (little-endian): {@code int length} (excludes itself), {@code int id},
 * {@code int type}, payload, two null bytes.
 *
 * <p>Two Minecraft quirks shape this class. The server takes exactly one packet per socket
 * read of at most 1460 bytes and drops the connection otherwise, so requests are never
 * pipelined and long commands are refused here. And it splits a response every 4096
 * <em>characters</em> without marking the last part, see {@link #execute}.
 */
public final class RconConnection implements Connection {

    private static final int TYPE_RESPONSE = 0;
    private static final int TYPE_COMMAND = 2;
    private static final int TYPE_AUTH_RESPONSE = 2;
    private static final int TYPE_AUTH = 3;

    /** id + type + two trailing null bytes. */
    private static final int OVERHEAD = 10;
    /** Longest command (UTF-8 bytes) that fits into the server's 1460-byte read. */
    static final int MAX_COMMAND_BYTES = 1460 - 4 - OVERHEAD;
    /** 4096 characters can take 12288 UTF-8 bytes; anything far beyond that is not RCON. */
    private static final int MAX_PACKET_BYTES = 64 * 1024;
    /** A part at least this long may be followed by another one. */
    private static final int SPLIT_THRESHOLD_BYTES = 4000;
    /** Upper bound of a whole response, so a misbehaving server cannot exhaust memory. */
    private static final int MAX_RESPONSE_BYTES = 4 * 1024 * 1024;

    private final Socket socket;
    private final DataInputStream in;
    private final OutputStream out;
    private final int readTimeoutMs;
    private int lastId;

    private RconConnection(Socket socket, int readTimeoutMs) throws IOException {
        this.socket = socket;
        this.readTimeoutMs = readTimeoutMs;
        this.in = new DataInputStream(new BufferedInputStream(socket.getInputStream()));
        this.out = socket.getOutputStream();
    }

    /** Connects and logs in. */
    public static RconConnection open(String host, int port, String password,
                                      int connectTimeoutMs, int readTimeoutMs) throws ConsoleException {
        String address = host + ":" + port;
        Socket socket = new Socket();
        try {
            socket.connect(new InetSocketAddress(host, port), connectTimeoutMs);
            socket.setTcpNoDelay(true);
            socket.setSoTimeout(readTimeoutMs);
            RconConnection connection = new RconConnection(socket, readTimeoutMs);
            connection.authenticate(password);
            return connection;
        } catch (ConsoleException e) {
            closeQuietly(socket);
            throw e;
        } catch (UnknownHostException e) {
            closeQuietly(socket);
            throw new ConsoleException("Unknown host: " + host, e);
        } catch (SocketTimeoutException e) {
            closeQuietly(socket);
            throw new ConsoleException(address + " did not answer in time", e);
        } catch (IOException e) {
            closeQuietly(socket);
            throw new ConsoleException("Could not connect to " + address + " (" + describe(e) + ")", e);
        }
    }

    private void authenticate(String password) throws IOException, ConsoleException {
        byte[] payload = password.getBytes(StandardCharsets.UTF_8);
        if (payload.length > MAX_COMMAND_BYTES) throw new ConsoleException("The password is too long");
        int id = send(TYPE_AUTH, payload);
        while (true) {
            Packet packet = read();
            if (packet.type != TYPE_AUTH_RESPONSE) continue; // Source servers send an empty response first
            if (packet.id == -1) throw new ConsoleException("Wrong RCON password");
            if (packet.id == id) return;
        }
    }

    /**
     * Runs a command and returns its complete output.
     *
     * <p>A long response arrives in several packets and nothing marks the last one. After a
     * part that may have a successor, a request of the (unused) response type is sent: the
     * server answers it only after everything before it, so its reply marks the end. It is
     * sent after the first part, never together with the command (see the class comment).
     *
     * <p>After an exception the connection is unusable and must be closed: a late response
     * would otherwise be taken for the answer to the next command.
     */
    @Override
    public String execute(String command) throws ConsoleException {
        byte[] payload = command.getBytes(StandardCharsets.UTF_8);
        if (payload.length > MAX_COMMAND_BYTES) {
            throw new ConsoleException("Not sent: the command is longer than RCON allows (" + MAX_COMMAND_BYTES + " bytes)");
        }
        try {
            int id = send(TYPE_COMMAND, payload);
            ByteArrayOutputStream response = new ByteArrayOutputStream();
            int endId = 0;
            while (true) {
                Packet packet = read();
                if (endId != 0 && packet.id == endId) break;
                if (packet.id == -1) throw new ConsoleException("The server no longer accepts this login");
                if (packet.id != id) continue;
                response.write(packet.payload);
                if (response.size() > MAX_RESPONSE_BYTES) throw new ConsoleException("The response is too large");
                if (endId == 0) {
                    if (packet.payload.length < SPLIT_THRESHOLD_BYTES) break;
                    endId = send(TYPE_RESPONSE, new byte[0]);
                }
            }
            return response.toString(StandardCharsets.UTF_8);
        } catch (SocketTimeoutException e) {
            throw new ConsoleException("The server did not answer within " + readTimeoutMs / 1000
                    + " seconds; the command may still have run", e);
        } catch (IOException e) {
            throw new ConsoleException("Connection lost before the server answered; the command may still have run", e);
        }
    }

    /** Whether {@code command} fits into one request. */
    static boolean fits(String command) {
        return command.getBytes(StandardCharsets.UTF_8).length <= MAX_COMMAND_BYTES;
    }

    @Override
    public List<String> players() throws ConsoleException {
        // Paper plugins may replace /list; the vanilla command keeps its namespace there, and only there.
        String output = execute("minecraft:list");
        if (!output.contains(":") || output.startsWith("Unknown")) output = execute("list");
        return parsePlayers(output);
    }

    /** "There are 2 of a max of 20 players online: Alex, Steve" */
    static List<String> parsePlayers(String output) {
        int colon = output.indexOf(": ");
        if (!output.startsWith("There are ") || colon < 0) return List.of();
        return Arrays.stream(output.substring(colon + 2).split(",")).map(String::strip)
                .filter(name -> !name.isEmpty() && name.indexOf(' ') < 0).toList();
    }

    /**
     * Whether the connection can take a command. Detects a server that closed it in the
     * meantime (e.g. a restart), so the caller can reconnect <em>before</em> sending: once a
     * command was sent, repeating it could run it twice.
     */
    @Override
    public boolean isUsable() {
        if (socket.isClosed()) return false;
        try {
            socket.setSoTimeout(1);
            try {
                in.read(); // end of stream, or data nobody asked for: start over either way
                return false;
            } catch (SocketTimeoutException e) {
                return true;
            } finally {
                socket.setSoTimeout(readTimeoutMs);
            }
        } catch (IOException e) {
            return false;
        }
    }

    /** Closes the connection; safe from any thread, and aborts a request in progress. */
    @Override
    public void close() {
        closeQuietly(socket);
    }

    @Override
    public boolean isClosed() {
        return socket.isClosed();
    }

    // --- packets ------------------------------------------------------------------------------

    private int send(int type, byte[] payload) throws IOException {
        lastId = lastId == Integer.MAX_VALUE ? 1 : lastId + 1;
        ByteBuffer packet = ByteBuffer.allocate(4 + OVERHEAD + payload.length).order(ByteOrder.LITTLE_ENDIAN);
        packet.putInt(OVERHEAD + payload.length).putInt(lastId).putInt(type).put(payload);
        out.write(packet.array()); // the two trailing null bytes are already there
        out.flush();
        return lastId;
    }

    private Packet read() throws IOException {
        int length = Integer.reverseBytes(in.readInt());
        if (length < OVERHEAD || length > MAX_PACKET_BYTES) {
            throw new IOException("invalid RCON packet length " + length);
        }
        byte[] data = new byte[length];
        in.readFully(data);
        ByteBuffer buffer = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN);
        int id = buffer.getInt();
        int type = buffer.getInt();
        byte[] payload = new byte[length - OVERHEAD];
        buffer.get(payload);
        return new Packet(id, type, payload);
    }

    private record Packet(int id, int type, byte[] payload) {}

    private static String describe(IOException e) {
        if (e instanceof EOFException) return "the server closed the connection";
        return e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName();
    }

    private static void closeQuietly(Socket socket) {
        try {
            socket.close();
        } catch (IOException ignored) {
            // nothing left to release
        }
    }
}
