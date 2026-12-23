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
 * Follows a HungerBridge server's console ({@code GET /server/stream}, server-sent events) and
 * writes it to the server's {@link ConsoleLog}, starting with its latest lines. Can show it in chat
 * too, from now on. Reconnects by itself and then continues where it stopped.
 */
final class ConsoleStream implements AutoCloseable {

    /** The server sends something every 15 s, so this is a dead connection. */
    private static final int SILENCE_SECONDS = 45;
    private static final int MAX_RETRY_SECONDS = 30;
    /** More would only push everything else out of the chat. */
    private static final int MAX_LINES_PER_SECOND = 20;
    /** Older lines to ask for at first. The server keeps the last 1000. */
    private static final int HISTORY = 200;

    /** What the HTTP client's threads hand over: a line, or the end of the response. */
    private sealed interface Event {
        record Line(String text) implements Event {}

        record End(HttpResponse<String> response, Throwable failure) implements Event {}
    }

    final SavedServer server;
    private final Endpoint.HungerBridge endpoint;
    private final ConsoleLog log;
    private final HttpClient client;
    private final Thread thread;
    /** Where to show it as well, or {@code null}. */
    private volatile Consumer<ChatLine> chat;
    private volatile boolean closed;
    private volatile boolean live;

    private long second;
    private int shown;
    private int skipped;

    ConsoleStream(SavedServer server, Endpoint.HungerBridge endpoint, int connectTimeoutMs, ConsoleLog log, Consumer<ChatLine> chat) {
        this.server = server;
        this.endpoint = endpoint;
        this.log = log;
        this.chat = chat;
        this.client = HungerBridgeConnection.client(connectTimeoutMs);
        this.thread = new Thread(this::run, "Sidedoor live console");
        thread.setDaemon(true);
        thread.start();
    }

    boolean isClosed() {
        return closed;
    }

    /** Whether lines arrive right now, as opposed to connecting. */
    boolean isLive() {
        return live;
    }

    Consumer<ChatLine> chat() {
        return chat;
    }

    /** {@code null}: no longer in chat. */
    void setChat(Consumer<ChatLine> chat) {
        this.chat = chat;
        if (chat != null && live) say(ChatLine.Color.YELLOW, "Live console on");
    }

    /** Never blocks. */
    @Override
    public void close() {
        closed = true;
        live = false;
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
                            show(line.substring(6), started);
                            log.setStreamPosition(id);
                        } else if (line.startsWith("data: ") && type.equals("ready")) {
                            JsonObject ready = JsonParser.parseString(line.substring(6)).getAsJsonObject();
                            if (log.streamPosition().isEmpty()) log.setStreamPosition(ready.get("epoch").getAsString() + "." + ready.get("seq").getAsLong());
                            if (interrupted) log.add(ConsoleLog.Kind.NOTICE, "Live console is back");
                            live = !closed;
                            if (!started || interrupted) say(ChatLine.Color.YELLOW, started ? "Live console is back" : "Live console on");
                            started = true;
                            interrupted = false;
                            wait = 1;
                        }
                    }
                }
                request.cancel(true);
                live = false;
                if (closed) return;
                if (end != null && end.response() != null && !(started && isTemporary(end.response().statusCode()))) {
                    HungerBridgeConnection.check(end.response()); // refused: trying again would not help
                }
                if (!started && end != null && end.failure() != null) {
                    throw HungerBridgeConnection.failure(endpoint.url(), end.failure(), "");
                }
                if (!interrupted) {
                    log.add(ConsoleLog.Kind.NOTICE, "Live console interrupted; reconnecting...");
                    say(ChatLine.Color.RED, "Live console interrupted; reconnecting...");
                }
                interrupted = true;
                TimeUnit.SECONDS.sleep(wait);
                wait = Math.min(MAX_RETRY_SECONDS, wait * 2);
            }
        } catch (ConsoleException e) {
            stopped(e.getMessage());
        } catch (InterruptedException | IllegalStateException | com.google.gson.JsonParseException | NullPointerException e) {
            stopped("the server sent something unexpected");
        } finally {
            close();
        }
    }

    private void stopped(String reason) {
        if (closed) return;
        log.add(ConsoleLog.Kind.FAILURE, "Live console off: " + reason);
        say(ChatLine.Color.RED, "Live console off: " + reason);
    }

    /** What a proxy in front of HungerBridge answers while the server restarts, or too many requests. */
    private static boolean isTemporary(int status) {
        return status >= 500 || status == 429;
    }

    private CompletableFuture<?> request(BlockingQueue<Event> events) {
        String position = log.streamPosition();
        HttpRequest.Builder request = HungerBridgeConnection.signed(endpoint, "GET", "/server/stream", position.isEmpty() ? "?history=" + HISTORY : "", null);
        if (!position.isEmpty()) request.header("Last-Event-ID", position);
        return client.sendAsync(request.build(), info -> info.statusCode() != 200
                        ? HttpResponse.BodySubscribers.ofString(StandardCharsets.UTF_8)
                        : HttpResponse.BodySubscribers.fromLineSubscriber(new Lines(events), lines -> "", StandardCharsets.UTF_8, null))
                .whenComplete((response, failure) -> events.add(new Event.End(response,
                        failure instanceof java.util.concurrent.CompletionException ? failure.getCause() : failure)));
    }

    /** {@code now}: not one of the older lines, which would only fill the chat. */
    private void show(String data, boolean now) {
        JsonObject event = JsonParser.parseString(data).getAsJsonObject();
        String level = event.has("level") ? event.get("level").getAsString() : "";
        String line = event.get("line").getAsString();
        record(event, level, line);
        if (now && chat != null) showInChat(level, line);
    }

    private void record(JsonObject event, String level, String line) {
        ConsoleLog.Kind kind = switch (level) {
            case "WARN" -> ConsoleLog.Kind.WARN;
            case "ERROR", "FATAL" -> ConsoleLog.Kind.ERROR;
            default -> ConsoleLog.Kind.INFO;
        };
        long time = event.has("time") ? event.get("time").getAsLong() : System.currentTimeMillis();
        // The line starts with time, thread and level, and names the logger unless it is one of Minecraft's.
        String logger = event.has("logger") ? event.get("logger").getAsString() : "";
        int start = line.indexOf("]: ");
        String text = event.has("message") && start >= 0 ? line.substring(start + 3) : line;
        String source = "";
        if (!logger.isEmpty() && text.startsWith("[" + logger + "] ")) {
            text = text.substring(logger.length() + 3);
            source = logger.substring(logger.lastIndexOf('.') + 1);
        }
        log.add(time, kind, source, text);
    }

    private void showInChat(String level, String line) {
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
        say(switch (level) {
            case "WARN" -> ChatLine.Color.YELLOW;
            case "ERROR", "FATAL" -> ChatLine.Color.RED;
            default -> ChatLine.Color.GRAY;
        }, line);
    }

    private void say(ChatLine.Color color, String text) {
        Consumer<ChatLine> output = chat;
        if (output != null) output.accept(ChatLine.from(server, color, text));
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
