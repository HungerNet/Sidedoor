package com.ifamishedx.sidedoor.common;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;

/**
 * What happened on one server's console, for the console window: commands run from here and their
 * output, and the live console. Kept in memory only. Callable from any thread.
 */
public final class ConsoleLog {

    /** The oldest entries make room for new ones. */
    static final int MAX_ENTRIES = 2_000;

    public enum Kind {
        /** Run from here, and what the server answered or why it did not. */
        COMMAND, OUTPUT, FAILURE,
        /** Lines of the live console, by level. */
        INFO, WARN, ERROR,
        /** From this mod. */
        NOTICE
    }

    /**
     * {@code number} increases by one with every entry. {@code time}: epoch milliseconds.
     * {@code source}: which mod or plugin logged it, or empty.
     */
    public record Entry(long number, long time, Kind kind, String source, String text) {}

    private final ArrayDeque<Entry> entries = new ArrayDeque<>();
    private long next;
    /** Where the live console continues, so that nothing is missing or shown twice; empty at first. */
    private String streamPosition = "";

    synchronized void add(Kind kind, String text) {
        add(System.currentTimeMillis(), kind, "", text);
    }

    synchronized void add(long time, Kind kind, String source, String text) {
        entries.add(new Entry(next++, time, kind, source, text.stripTrailing().replace("\r", "").replace("\t", "    ")));
        if (entries.size() > MAX_ENTRIES) entries.remove();
    }

    /** Number of the oldest entry there is, or of the next one if there is none. */
    public synchronized long first() {
        return entries.isEmpty() ? next : entries.getFirst().number();
    }

    /** The entries from {@code number} on. */
    public synchronized List<Entry> since(long number) {
        if (number >= next) return List.of();
        List<Entry> found = new ArrayList<>();
        for (Entry entry : entries) {
            if (entry.number() >= number) found.add(entry);
        }
        return found;
    }

    public synchronized void clear() {
        entries.clear();
    }

    synchronized String streamPosition() {
        return streamPosition;
    }

    synchronized void setStreamPosition(String position) {
        streamPosition = position;
    }
}
