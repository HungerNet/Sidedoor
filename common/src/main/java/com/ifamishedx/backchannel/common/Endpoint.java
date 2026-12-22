package com.ifamishedx.backchannel.common;

import java.net.URI;
import java.net.URISyntaxException;
import java.util.regex.Pattern;

/** Where a saved server's console is, and the credentials for it. */
public sealed interface Endpoint {

    /** Without credentials, for display and logs. */
    String address();

    /** Name of the connection type. */
    String type();

    Connection connect(int connectTimeoutMs, int readTimeoutMs) throws ConsoleException;

    record Rcon(String host, int port, String password) implements Endpoint {

        public static final int DEFAULT_PORT = 25575;

        public Rcon {
            if (host.isBlank()) throw new IllegalArgumentException("The host is missing");
            if (port < 1 || port > 65535) throw new IllegalArgumentException("The port must be between 1 and 65535");
            if (password.isEmpty()) throw new IllegalArgumentException("The password is missing");
        }

        @Override
        public String address() {
            return (host.indexOf(':') >= 0 ? "[" + host + "]" : host) + ":" + port;
        }

        @Override
        public String type() {
            return "RCON";
        }

        @Override
        public Connection connect(int connectTimeoutMs, int readTimeoutMs) throws ConsoleException {
            return RconConnection.open(host, port, password, connectTimeoutMs, readTimeoutMs);
        }

        /** Without the password, so it cannot end up in a log. */
        @Override
        public String toString() {
            return "rcon " + address();
        }
    }

    /** {@code url} is only scheme, host and port: the API is always at the root. */
    record HungerBridge(String url, String tokenId, String secret) implements Endpoint {

        private static final Pattern SECRET = Pattern.compile("[0-9a-fA-F]{64}");
        private static final Pattern TOKEN_ID = Pattern.compile("[\\x21-\\x7e]+");

        public HungerBridge {
            url = baseUrl(url);
            if (!TOKEN_ID.matcher(tokenId).matches()) throw new IllegalArgumentException("The token ID is missing or invalid");
            if (!SECRET.matcher(secret).matches()) throw new IllegalArgumentException("The token secret must be 64 hexadecimal characters");
        }

        /** Checks {@code text} and reduces it to {@code scheme://host:port}. */
        public static String baseUrl(String text) {
            try {
                URI uri = new URI(text.strip());
                boolean http = "http".equalsIgnoreCase(uri.getScheme()) || "https".equalsIgnoreCase(uri.getScheme());
                if (!http || uri.getHost() == null || uri.getUserInfo() != null) throw new URISyntaxException(text, "not an HTTP address");
                return uri.getScheme().toLowerCase() + "://" + uri.getHost() + (uri.getPort() < 0 ? "" : ":" + uri.getPort());
            } catch (URISyntaxException e) {
                throw new IllegalArgumentException("The address must look like http://host:1913");
            }
        }

        @Override
        public String address() {
            return url;
        }

        @Override
        public String type() {
            return "HungerBridge";
        }

        @Override
        public Connection connect(int connectTimeoutMs, int readTimeoutMs) throws ConsoleException {
            return HungerBridgeConnection.open(this, connectTimeoutMs, readTimeoutMs);
        }

        @Override
        public String toString() {
            return "hungerbridge " + url;
        }
    }
}
