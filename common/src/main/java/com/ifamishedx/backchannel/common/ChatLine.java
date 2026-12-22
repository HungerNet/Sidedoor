package com.ifamishedx.backchannel.common;

import java.util.ArrayList;
import java.util.List;

/**
 * A chat line as colored parts, independent of Minecraft's text classes. Part text may
 * contain legacy {@code §} codes, which servers send in command output.
 */
public record ChatLine(List<Part> parts) {

    /** Names match Minecraft's {@code ChatFormatting}. */
    public enum Color { GOLD, YELLOW, GREEN, RED, GRAY, AQUA, WHITE }

    public record Part(Color color, String text) {}

    private static final String PREFIX = "[Backchannel] ";

    public static ChatLine of(Color color, String text) {
        return new ChatLine(List.of(new Part(color, text)));
    }

    public ChatLine and(Color color, String text) {
        List<Part> all = new ArrayList<>(parts);
        all.add(new Part(color, text));
        return new ChatLine(List.copyOf(all));
    }

    public static ChatLine info(String text) { return of(Color.YELLOW, PREFIX + text); }
    public static ChatLine success(String text) { return of(Color.GREEN, PREFIX + text); }
    public static ChatLine error(String text) { return of(Color.RED, PREFIX + text); }

    /** A line that belongs to one server, so output of several is not mixed up. */
    public static ChatLine from(SavedServer server, Color color, String text) {
        return of(color, "[" + server.name() + "] " + text);
    }
}
