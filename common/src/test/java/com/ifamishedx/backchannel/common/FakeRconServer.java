package com.ifamishedx.backchannel.common;

import java.io.BufferedInputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Function;

/**
 * Behaves like Minecraft's {@code RconClient} thread, including its quirks: one packet per read
 * of at most 1460 bytes (anything else drops the connection), and responses split every 4096
 * characters.
 */
final class FakeRconServer implements AutoCloseable {

    static final String PASSWORD = "p@ss w0rd!#\u00e9";

    final List<String> commands = new CopyOnWriteArrayList<>();
    private final List<Socket> clients = new CopyOnWriteArrayList<>();
    private final ServerSocket server;
    private final Function<String, String> handler;

    /** {@code handler} returns the output of a command, or null to never answer it. */
    FakeRconServer(Function<String, String> handler) throws IOException {
        this.handler = handler;
        this.server = new ServerSocket(0, 50, InetAddress.getLoopbackAddress());
        start(() -> {
            while (true) {
                Socket client = server.accept();
                clients.add(client);
                start(() -> serve(client));
            }
        });
    }

    int port() {
        return server.getLocalPort();
    }

    int connections() {
        return clients.size();
    }

    /** What a server restart looks like to a connected client. */
    void dropClients() throws IOException {
        for (Socket client : clients) client.close();
    }

    @Override
    public void close() throws IOException {
        server.close();
        dropClients();
    }

    private void serve(Socket client) throws IOException {
        try (client) {
            BufferedInputStream in = new BufferedInputStream(client.getInputStream());
            byte[] buffer = new byte[1460];
            boolean authenticated = false;
            while (true) {
                int read = in.read(buffer, 0, 1460);
                if (read < 10) return;
                ByteBuffer packet = ByteBuffer.wrap(buffer, 0, read).order(ByteOrder.LITTLE_ENDIAN);
                if (packet.getInt() != read - 4) return;
                int id = packet.getInt();
                int type = packet.getInt();
                String text = new String(buffer, 12, read - 14, StandardCharsets.UTF_8);
                if (type == 3) {
                    authenticated = text.equals(PASSWORD);
                    send(client, authenticated ? id : -1, 2, "");
                } else if (type != 2) {
                    respond(client, id, "Unknown request " + Integer.toHexString(type));
                } else if (!authenticated) {
                    send(client, -1, 2, "");
                } else {
                    commands.add(text);
                    String output = handler.apply(text);
                    if (output != null) respond(client, id, output);
                }
            }
        }
    }

    private static void respond(Socket client, int id, String output) throws IOException {
        do {
            int length = Math.min(4096, output.length());
            send(client, id, 0, output.substring(0, length));
            output = output.substring(length);
        } while (!output.isEmpty());
    }

    private static void send(Socket client, int id, int type, String text) throws IOException {
        byte[] payload = text.getBytes(StandardCharsets.UTF_8);
        ByteBuffer packet = ByteBuffer.allocate(14 + payload.length).order(ByteOrder.LITTLE_ENDIAN);
        packet.putInt(10 + payload.length).putInt(id).putInt(type).put(payload);
        OutputStream out = client.getOutputStream();
        out.write(packet.array());
        out.flush();
    }

    private interface IoTask {
        void run() throws IOException;
    }

    private static void start(IoTask task) {
        Thread thread = new Thread(() -> {
            try {
                task.run();
            } catch (IOException ignored) {
                // socket closed by the test
            }
        });
        thread.setDaemon(true);
        thread.start();
    }
}
