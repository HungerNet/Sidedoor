package com.ifamishedx.backchannel.common;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.net.ConnectException;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.http.HttpClient;
import java.net.http.HttpConnectTimeoutException;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * Client of the HungerBridge HTTP API, protocol v2 (HungerBridge 5.x). Every request is signed
 * with the token's secret, which is never sent.
 */
public final class HungerBridgeConnection implements Connection {

    private static final String PROTOCOL = "2";
    /** Longer waits are reported instead: the player is looking at the chat. */
    private static final int MAX_RETRY_AFTER_SECONDS = 3;

    private final Endpoint.HungerBridge endpoint;
    private final HttpClient client;
    private final int timeoutMs;
    private volatile boolean closed;

    private HungerBridgeConnection(Endpoint.HungerBridge endpoint, int connectTimeoutMs, int readTimeoutMs) {
        this.endpoint = endpoint;
        this.client = client(connectTimeoutMs);
        this.timeoutMs = connectTimeoutMs + readTimeoutMs;
    }

    /** Checks the token. HTTP has no session to keep; this only tells early if something is wrong. */
    static HungerBridgeConnection open(Endpoint.HungerBridge endpoint, int connectTimeoutMs, int readTimeoutMs) throws ConsoleException {
        HungerBridgeConnection connection = new HungerBridgeConnection(endpoint, connectTimeoutMs, readTimeoutMs);
        try {
            connection.request("GET", "/auth/check", null);
            return connection;
        } catch (ConsoleException e) {
            connection.close();
            throw e;
        }
    }

    @Override
    public String execute(String command) throws ConsoleException {
        JsonObject body = new JsonObject();
        body.addProperty("command", command);
        body.addProperty("show_console", false);
        return String.join("\n", strings(request("POST", "/server/run", body), "output"));
    }

    @Override
    public List<String> players() throws ConsoleException {
        return strings(request("GET", "/players/list", null), "players");
    }

    @Override
    public boolean isUsable() {
        return !closed;
    }

    @Override
    public boolean isClosed() {
        return closed;
    }

    @Override
    public void close() {
        closed = true;
        client.shutdownNow();
    }

    /**
     * Redeems a one-time pickup link ({@code http://host:1913/pickup/<uuid>?passkey=<hex>}, from
     * {@code /hb token create}) for the token.
     */
    static Endpoint.HungerBridge pair(String link, int connectTimeoutMs, int readTimeoutMs) throws ConsoleException {
        String base;
        try {
            base = Endpoint.HungerBridge.baseUrl(link);
        } catch (IllegalArgumentException e) {
            throw new ConsoleException(e.getMessage());
        }
        if (!isPickupLink(link)) throw new ConsoleException("A pickup link looks like http://host:1913/pickup/...?passkey=...");
        URI uri = URI.create(link.strip());
        HttpClient client = client(connectTimeoutMs);
        try {
            HttpResponse<String> response = send(client, base, HttpRequest.newBuilder(
                    URI.create(base + uri.getRawPath() + "?" + uri.getRawQuery())).build(), connectTimeoutMs + readTimeoutMs);
            JsonObject json = json(response.body());
            if (response.statusCode() == 404 && protocol(response) != null) {
                throw new ConsoleException("The pickup link was already used or has expired. Create a new token.");
            }
            check(response, json);
            return new Endpoint.HungerBridge(base, string(json, "token_id"), string(json, "token_secret"));
        } catch (IllegalArgumentException e) {
            throw new ConsoleException("The server sent an invalid token", e);
        } finally {
            client.shutdownNow();
        }
    }

    static boolean isPickupLink(String text) {
        try {
            URI uri = new URI(text.strip());
            return uri.getRawPath() != null && uri.getRawPath().startsWith("/pickup/")
                    && uri.getRawQuery() != null && uri.getRawQuery().startsWith("passkey=");
        } catch (URISyntaxException e) {
            return false;
        }
    }

    // --- requests -----------------------------------------------------------------------------

    static HttpClient client(int connectTimeoutMs) {
        return HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1)
                .followRedirects(HttpClient.Redirect.NEVER) // a signature is for one address only
                .connectTimeout(Duration.ofMillis(connectTimeoutMs))
                .build();
    }

    private JsonObject request(String method, String path, JsonObject body) throws ConsoleException {
        for (int attempt = 0; ; attempt++) {
            HttpResponse<String> response = send(client, endpoint.url(), signed(endpoint, method, path, "", body).build(), timeoutMs);
            // Throttled requests are refused before anything happens, so only these are repeated.
            if (response.statusCode() == 429 && attempt == 0) {
                long seconds = response.headers().firstValue("Retry-After").filter(s -> s.matches("\\d{1,4}")).map(Long::parseLong).orElse(1L);
                if (seconds <= MAX_RETRY_AFTER_SECONDS) {
                    try {
                        Thread.sleep(Math.max(1, seconds) * 1000);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                        throw new ConsoleException("Disconnected", e);
                    }
                    continue;
                }
            }
            JsonObject json = json(response.body());
            check(response, json);
            return json;
        }
    }

    /** {@code query} (with its "?") is not part of the signature. */
    static HttpRequest.Builder signed(Endpoint.HungerBridge endpoint, String method, String path, String query, JsonObject body) {
        String content = body == null ? "" : canonical(body);
        String timestamp = Long.toString(System.currentTimeMillis() / 1000);
        String nonce = UUID.randomUUID().toString();
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create(endpoint.url() + path + query))
                .method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(content))
                .header("X-Auth-Id", endpoint.tokenId())
                .header("X-Auth-Timestamp", timestamp)
                .header("X-Auth-Nonce", nonce)
                .header("X-Auth-Signature", sign(endpoint.secret(), method, path, timestamp, nonce, content));
        if (body != null) request.header("Content-Type", "application/json");
        return request;
    }

    private static HttpResponse<String> send(HttpClient client, String url, HttpRequest request, int timeoutMs) throws ConsoleException {
        CompletableFuture<HttpResponse<String>> future = client.sendAsync(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        String unsure = request.method().equals("POST") ? "; the command may still have run" : "";
        try {
            return future.get(timeoutMs, TimeUnit.MILLISECONDS);
        } catch (TimeoutException e) {
            throw new ConsoleException(url + " did not answer in time" + unsure, e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new ConsoleException("Disconnected", e);
        } catch (CancellationException e) {
            throw new ConsoleException("Disconnected", e);
        } catch (ExecutionException e) {
            throw failure(url, e.getCause(), unsure);
        } finally {
            future.cancel(true); // does nothing to a finished request
        }
    }

    static ConsoleException failure(String url, Throwable cause, String unsure) {
        if (cause instanceof ConnectException || cause instanceof HttpConnectTimeoutException) {
            return new ConsoleException("Could not connect to " + url, cause);
        }
        String reason = cause.getMessage() == null ? cause.getClass().getSimpleName() : cause.getMessage();
        return new ConsoleException("Connection to " + url + " failed (" + reason + ")" + unsure, cause);
    }

    private static JsonObject json(String text) {
        try {
            JsonElement json = JsonParser.parseString(text);
            return json.isJsonObject() ? json.getAsJsonObject() : new JsonObject();
        } catch (JsonParseException e) {
            return new JsonObject(); // not HungerBridge; check() tells by the missing header
        }
    }

    private static String protocol(HttpResponse<?> response) {
        return response.headers().firstValue("X-HungerBridge-Protocol").orElse(null);
    }

    static void check(HttpResponse<String> response) throws ConsoleException {
        check(response, json(response.body()));
    }

    /** Turns anything but a success into a message for the player. */
    private static void check(HttpResponse<?> response, JsonObject json) throws ConsoleException {
        String protocol = protocol(response);
        if (protocol == null) throw new ConsoleException("There is no HungerBridge at this address");
        if (!protocol.equals(PROTOCOL)) {
            throw new ConsoleException("This HungerBridge speaks protocol " + protocol + "; Backchannel needs HungerBridge 5 (protocol " + PROTOCOL + ")");
        }
        if (response.statusCode() == 200) return;
        String reason = string(json, "reason");
        String message = string(json, "message");
        throw new ConsoleException(switch (reason.isEmpty() ? string(json, "error") : reason) {
            case "invalid_credentials", "missing_credentials" -> "HungerBridge does not accept this token";
            case "timestamp_out_of_range" -> "This computer's clock and the server's differ too much";
            case "token_revoked" -> "This token was revoked";
            case "token_expired" -> "This token has expired";
            case "ip_not_allowed" -> "HungerBridge does not allow your IP address (security.yaml)";
            case "forbidden" -> "This token is not allowed to do that" + (message.isEmpty() ? "" : " (" + message + ")");
            case "rate_limited" -> "Too many requests; wait a moment";
            case "command_timeout" -> "The server did not run the command in time; it may still run";
            default -> message.isEmpty() ? "HungerBridge answered with HTTP " + response.statusCode() : message;
        });
    }

    // --- protocol -----------------------------------------------------------------------------

    static String sign(String secret, String method, String path, String timestamp, String nonce, String canonicalBody) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(HexFormat.of().parseHex(secret), "HmacSHA256"));
            String text = method + "\n" + path + "\n" + timestamp + "\n" + nonce + "\n" + canonicalBody;
            return HexFormat.of().formatHex(mac.doFinal(text.getBytes(StandardCharsets.UTF_8)));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("every Java runtime has HmacSHA256", e);
        }
    }

    /** JSON with sorted keys, no whitespace and only ASCII, as both sides sign it. */
    static String canonical(JsonElement json) {
        StringBuilder out = new StringBuilder();
        canonical(json, out);
        return out.toString();
    }

    private static void canonical(JsonElement json, StringBuilder out) {
        if (json.isJsonObject()) {
            char separator = '{';
            for (Map.Entry<String, JsonElement> entry : new TreeMap<>(json.getAsJsonObject().asMap()).entrySet()) {
                quote(entry.getKey(), out.append(separator));
                canonical(entry.getValue(), out.append(':'));
                separator = ',';
            }
            out.append(separator == '{' ? "{}" : "}");
        } else if (json.isJsonArray()) {
            char separator = '[';
            for (JsonElement element : json.getAsJsonArray()) {
                canonical(element, out.append(separator));
                separator = ',';
            }
            out.append(separator == '[' ? "[]" : "]");
        } else if (json.isJsonPrimitive() && json.getAsJsonPrimitive().isString()) {
            quote(json.getAsString(), out);
        } else {
            out.append(json);
        }
    }

    private static void quote(String text, StringBuilder out) {
        out.append('"');
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            switch (c) {
                case '"' -> out.append("\\\"");
                case '\\' -> out.append("\\\\");
                case '\b' -> out.append("\\b");
                case '\f' -> out.append("\\f");
                case '\n' -> out.append("\\n");
                case '\r' -> out.append("\\r");
                case '\t' -> out.append("\\t");
                default -> {
                    if (c < 0x20 || c > 0x7f) out.append(String.format("\\u%04x", (int) c));
                    else out.append(c);
                }
            }
        }
        out.append('"');
    }

    private static String string(JsonObject json, String key) {
        JsonElement value = json.get(key);
        return value != null && value.isJsonPrimitive() ? value.getAsString() : "";
    }

    private static List<String> strings(JsonObject json, String key) {
        List<String> result = new ArrayList<>();
        if (json.get(key) instanceof JsonArray array) {
            for (JsonElement element : array) {
                if (element.isJsonPrimitive()) result.add(element.getAsString());
            }
        }
        return result;
    }
}
