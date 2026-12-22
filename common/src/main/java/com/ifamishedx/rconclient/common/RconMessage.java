package com.ifamishedx.rconclient.common;

import java.util.ArrayList;
import java.util.List;

/**
 * A chat line as colored parts, rendered by each loader with its own text API. Part text may
 * contain legacy {@code §} codes, which servers send in command output.
 */
public record RconMessage(List<Part> parts) {

    /** Names match both Minecraft's {@code ChatFormatting} and Adventure's {@code NamedTextColor}. */
    public enum Color { GOLD, YELLOW, GREEN, RED, GRAY, AQUA, WHITE }

    public record Part(Color color, String text) {}

    private static final String PREFIX = "[RCON] ";

    public static RconMessage of(Color color, String text) {
        return new RconMessage(List.of(new Part(color, text)));
    }

    public RconMessage and(Color color, String text) {
        List<Part> all = new ArrayList<>(parts);
        all.add(new Part(color, text));
        return new RconMessage(List.copyOf(all));
    }

    public static RconMessage info(String text) { return of(Color.YELLOW, PREFIX + text); }
    public static RconMessage success(String text) { return of(Color.GREEN, PREFIX + text); }
    public static RconMessage error(String text) { return of(Color.RED, PREFIX + text); }
    public static RconMessage muted(String text) { return of(Color.GRAY, PREFIX + text); }
}
