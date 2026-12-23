package com.ifamishedx.sidedoor.common;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Flow;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

/**
 * Shows a HungerBridge server's console live ({@code GET /server/stream}, server-sent events),
 * from now on. Reconnects by itself and then continues where it stopped.
 */
final class ConsoleStream implements AutoCloseable {

    /** The server sends something every 15 s, so this is a dead connection. */
    private static final int SILENCE_SECONDS = 45;
    private static final int MAX_RETRY_SECONDS = 30;
    /** More would only push everything else out of the chat. */
    private static final int MAX_LINES_PER_SECOND = 20;

    /** What the HTTP client's threads hand over: a line, or the end of the response. */
    private sealed interface Event {
        record Line(String text) implements Event {}

        record End(HttpResponse<String> response, Throwable failure) implements Event {}
    }

    final SavedServer server;
    private final Endpoint.HungerBridge endpoint;
    private final Consumer<ChatLine> output;
    private final HttpClient client;
    private final Thread thread;
    private volatile boolean closed;

    private String lastId = "";
    private long second;
    private int shown;
    private int skipped;

    ConsoleStream(SavedServer server, Endpoint.HungerBridge endpoint, int connectTimeoutMs, Consumer<ChatLine> output) {
        this.server = server;
        this.endpoint = endpoint;
        this.output = output;
        this.client = HungerBridgeConnection.client(connectTimeoutMs);
        this.thread = new Thread(this::run, "Sidedoor live console");
        thread.setDaemon(true);
        thread.start();
    }

    boolean isClosed() {
        return closed;
    }

    /** Never blocks. */
    @Override
    public void close() {
        closed = true;
        client.shutdownNow();
        thread.interrupt();
    }

    private void run() {
        int wait = 1;
        boolean started = false;
        boolean interrupted = false;
        try {
            while (!closed) {
                BlockingQueue<Event> events = new LinkedBlockingQueue<>();
                CompletableFuture<?> request = request(events);
                Event.End end = null;
                String id = "";
                String type = "";
                while (end == null) {
                    Event event = events.poll(SILENCE_SECONDS, TimeUnit.SECONDS);
                    if (event == null) break;
                    if (event instanceof Event.End last) {
                        end = last;
                    } else if (event instanceof Event.Line(String line)) {
                        if (line.startsWith("id: ")) {
                            id = line.substring(4);
                        } else if (line.startsWith("event: ")) {
                            type = line.substring(7);
                        } else if (line.startsWith("data: ") && type.equals("log")) {
                            show(line.substring(6));
                            lastId = id;
                        } else if (line.startsWith("data: ") && type.equals("ready")) {
                            JsonObject ready = JsonParser.parseString(line.substring(6)).getAsJsonObject();
                            if (lastId.isEmpty()) lastId = ready.get("epoch").getAsString() + "." + ready.get("seq").getAsLong();
                            if (!started || interrupted) say(ChatLine.Color.YELLOW, started ? "Live console is back" : "Live console on");
                            started = true;
                            interrupted = false;
                            wait = 1;
                        }
                    }
                }
                request.cancel(true);
                if (closed) return;
                if (end != null && end.response() != null && !(started && isTemporary(end.response().statusCode()))) {
                    HungerBridgeConnection.check(end.response()); // refused: trying again would not help
                }
                if (!started && end != null && end.failure() != null) {
                    throw HungerBridgeConnection.failure(endpoint.url(), end.failure(), "");
                }
                if (!interrupted) say(ChatLine.Color.RED, "Live console interrupted; reconnecting...");
                interrupted = true;
                TimeUnit.SECONDS.sleep(wait);
                wait = Math.min(MAX_RETRY_SECONDS, wait * 2);
            }
        } catch (ConsoleException e) {
            if (!closed) say(ChatLine.Color.RED, "Live console off: " + e.getMessage());
        } catch (InterruptedException | IllegalStateException | com.google.gson.JsonParseException | NullPointerException e) {
            if (!closed) say(ChatLine.Color.RED, "Live console off: the server sent something unexpected");
        } finally {
            close();
        }
    }

    /** What a proxy in front of HungerBridge answers while the server restarts, or too many requests. */
    private static boolean isTemporary(int status) {
        return status >= 500 || status == 429;
    }

    private CompletableFuture<?> request(BlockingQueue<Event> events) {
        HttpRequest.Builder request = HungerBridgeConnection.signed(endpoint, "GET", "/server/stream", "", null);
        if (!lastId.isEmpty()) request.header("Last-Event-ID", lastId);
        return client.sendAsync(request.build(), info -> info.statusCode() != 200
                        ? HttpResponse.BodySubscribers.ofString(StandardCharsets.UTF_8)
                        : HttpResponse.BodySubscribers.fromLineSubscriber(new Lines(events), lines -> "", StandardCharsets.UTF_8, null))
                .whenComplete((response, failure) -> events.add(new Event.End(response,
                        failure instanceof java.util.concurrent.CompletionException ? failure.getCause() : failure)));
    }

    private void show(String data) {
        JsonObject event = JsonParser.parseString(data).getAsJsonObject();
        long now = System.nanoTime() / 1_000_000_000;
        if (now != second) {
            if (skipped > 0) say(ChatLine.Color.YELLOW, "(" + skipped + " lines skipped)");
            second = now;
            shown = 0;
            skipped = 0;
        }
        if (++shown > MAX_LINES_PER_SECOND) {
            skipped++;
            return;
        }
        String level = event.has("level") ? event.get("level").getAsString() : "";
        say(switch (level) {
            case "WARN" -> ChatLine.Color.YELLOW;
            case "ERROR", "FATAL" -> ChatLine.Color.RED;
            default -> ChatLine.Color.GRAY;
        }, event.get("line").getAsString());
    }

    private void say(ChatLine.Color color, String text) {
        output.accept(ChatLine.from(server, color, text));
    }

    private record Lines(BlockingQueue<Event> events) implements Flow.Subscriber<String> {

        @Override
        public void onSubscribe(Flow.Subscription subscription) {
            subscription.request(Long.MAX_VALUE);
        }

        @Override
        public void onNext(String line) {
            events.add(new Event.Line(line));
        }

        @Override
        public void onError(Throwable failure) {} // completes the request, see request()

        @Override
        public void onComplete() {}
    }
}
