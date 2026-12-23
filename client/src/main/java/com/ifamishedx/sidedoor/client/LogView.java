package com.ifamishedx.sidedoor.client;

import com.ifamishedx.sidedoor.common.ConsoleLog;
import com.ifamishedx.sidedoor.common.ConsoleLog.Entry;
import com.ifamishedx.sidedoor.common.ConsoleLog.Kind;
import net.minecraft.ChatFormatting;
import net.minecraft.client.gui.Font;
import net.minecraft.locale.Language;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.FormattedText;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.Style;
import net.minecraft.util.FormattedCharSequence;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/** The scrolling part of the console window: wraps, filters, highlights, selects and draws a {@link ConsoleLog}. */
final class LogView {

    enum Filter {
        ALL("All"), WARNINGS("Warnings"), ERRORS("Errors");

        final String label;

        Filter(String label) {
            this.label = label;
        }

        boolean shows(Kind kind) {
            boolean error = kind == Kind.ERROR || kind == Kind.FAILURE;
            return this == ALL || error || this == WARNINGS && kind == Kind.WARN;
        }
    }

    private static final int ROW = 10;
    private static final int PADDING = 4;
    private static final int BAR = 3;
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("HH:mm:ss").withZone(ZoneId.systemDefault());

    /** Longer entries of the live console, which are stack traces, are folded to this many lines. */
    private static final int FOLDED = 3;

    /**
     * One line on the screen; {@code first} of its entry. {@code plain}: its text as drawn.
     * {@code fold}: a click shows or hides the rest of the entry.
     */
    private record Row(Entry entry, boolean first, FormattedCharSequence text, String plain, boolean fold) {}

    private final Font font;
    private final int timeWidth;
    private ConsoleLog log;
    private Filter filter = Filter.ALL;
    private String query = "";
    private int left;
    private int top;
    private int right;
    private int bottom;
    private float scale = 1;

    private final List<Row> rows = new ArrayList<>();
    private final Set<Long> unfolded = new HashSet<>();
    private long next;
    /** Distance from the newest line, in the view's own pixels: where it is and where it is going. */
    private double scroll;
    private double scrollTarget;
    private long lastFrame;
    private int unread;
    private long selectionStart = -1;
    private long selectionEnd = -1;

    LogView(Font font) {
        this.font = font;
        this.timeWidth = font.width("00:00:00");
    }

    void place(int left, int top, int right, int bottom, float scale) {
        this.left = left;
        this.top = top;
        this.right = right;
        this.bottom = bottom;
        this.scale = scale;
        rebuild();
    }

    void show(ConsoleLog log) {
        if (log == this.log) return;
        this.log = log;
        unfolded.clear();
        select(-1, -1);
        scrollToEnd();
        scroll = 0;
        rebuild();
    }

    void filter(Filter filter, String query) {
        String lower = query.strip().toLowerCase(Locale.ROOT);
        if (filter == this.filter && lower.equals(this.query)) return;
        this.filter = filter;
        this.query = lower;
        scrollToEnd();
        scroll = 0;
        rebuild();
    }

    boolean isFiltered() {
        return filter != Filter.ALL || !query.isEmpty();
    }

    boolean isEmpty() {
        return rows.isEmpty();
    }

    /** Lines that arrived below while the player was reading further up. */
    int unread() {
        return unread;
    }

    boolean isAtEnd() {
        return scrollTarget < 1;
    }

    // --- content ------------------------------------------------------------------------------

    private void rebuild() {
        rows.clear();
        next = 0;
        update();
        unread = 0;
        scrollTarget = Math.min(scrollTarget, maxScroll());
    }

    private void update() {
        if (log == null || right <= left) return;
        long first = log.first();
        int old = 0;
        while (old < rows.size() && rows.get(old).entry().number() < first) old++;
        if (old > 0) rows.subList(0, old).clear();
        int before = rows.size();
        for (Entry entry : log.since(next)) {
            next = entry.number() + 1;
            if (filter.shows(entry.kind()) && matches(entry)) wrap(entry);
        }
        int added = rows.size() - before;
        if (added > 0 && !isAtEnd()) { // keep in place what is being read
            scrollTarget += added * ROW;
            scroll += added * ROW;
            unread += added;
        }
        scrollTarget = Math.min(scrollTarget, maxScroll());
        if (isAtEnd()) unread = 0;
    }

    private boolean matches(Entry entry) {
        return query.isEmpty() || (entry.source() + " " + plain(entry.text())).toLowerCase(Locale.ROOT).contains(query);
    }

    private void wrap(Entry entry) {
        MutableComponent text = Component.empty();
        if (!entry.source().isEmpty()) {
            text.append(Component.literal(entry.source() + "  ").withStyle(Style.EMPTY.withColor(Draw.BLUE & 0xFFFFFF)));
        }
        text.append(Component.literal(entry.text()));
        int start = rows.size();
        for (FormattedText line : font.splitIgnoringLanguage(text, Math.max(40, width() - textLeft() - BAR - PADDING))) {
            FormattedCharSequence drawn = Language.getInstance().getVisualOrder(line);
            StringBuilder plain = new StringBuilder();
            drawn.accept((index, style, character) -> {
                plain.appendCodePoint(character);
                return true;
            });
            rows.add(new Row(entry, rows.size() == start, drawn, plain.toString(), false));
        }
        fold(entry, start);
    }

    private void fold(Entry entry, int start) {
        boolean live = entry.kind() == Kind.INFO || entry.kind() == Kind.WARN || entry.kind() == Kind.ERROR;
        int hidden = rows.size() - start - FOLDED;
        if (!live || hidden < 3 || !query.isEmpty()) return;
        String label = "Show less";
        if (!unfolded.contains(entry.number())) {
            rows.subList(start + FOLDED, rows.size()).clear();
            label = "Show " + hidden + " more lines";
        }
        rows.add(new Row(entry, false, Component.literal(label).getVisualOrderText(), label, true));
    }

    private static String plain(String text) {
        String stripped = ChatFormatting.stripFormatting(text);
        return stripped == null ? "" : stripped;
    }

    private int width() {
        return (int) ((right - left) / scale);
    }

    private double viewHeight() {
        return (bottom - top) / scale;
    }

    private int textLeft() {
        return PADDING + 4 + timeWidth + 14;
    }

    // --- scrolling ----------------------------------------------------------------------------

    private double maxScroll() {
        return Math.max(0, rows.size() * ROW + 2 * PADDING - viewHeight());
    }

    void scrollLines(double lines) {
        scrollTarget = Math.max(0, Math.min(maxScroll(), scrollTarget + lines * ROW));
        if (isAtEnd()) unread = 0;
    }

    void scrollPages(double pages) {
        scrollLines(pages * Math.max(1, viewHeight() / ROW - 2));
    }

    void scrollToEnd() {
        scrollTarget = 0;
        unread = 0;
    }

    boolean isOverScrollbar(double x, double y) {
        return maxScroll() > 0 && x >= right - 8 && x < right && y >= top && y < bottom;
    }

    /** Moves the middle of the scrollbar to {@code y}. */
    void dragScrollbar(double y) {
        double thumb = thumbHeight();
        double free = bottom - top - thumb;
        double share = free <= 0 ? 0 : (y - top - thumb / 2) / free;
        scrollTarget = Math.max(0, Math.min(maxScroll(), (1 - share) * maxScroll()));
        scroll = scrollTarget;
        if (isAtEnd()) unread = 0;
    }

    private double thumbHeight() {
        return Math.max(14, (bottom - top) * viewHeight() / (viewHeight() + maxScroll()));
    }

    // --- selection ----------------------------------------------------------------------------

    boolean contains(double x, double y) {
        return x >= left && x < right && y >= top && y < bottom;
    }

    /** Number of the entry there, or -1. */
    long entryAt(double x, double y) {
        int row = rowAt(x, y);
        return row < 0 ? -1 : rows.get(row).entry().number();
    }

    private int rowAt(double x, double y) {
        if (!contains(x, y)) return -1;
        int row = (int) Math.floor(((y - top) / scale - firstRowTop()) / ROW);
        return row >= rows.size() ? -1 : Math.max(-1, row);
    }

    /** Shows or hides the rest of an entry if that is what is at this place. */
    boolean clickFold(double x, double y) {
        int index = rowAt(x, y);
        if (index < 0 || !rows.get(index).fold()) return false;
        long entry = rows.get(index).entry().number();
        if (!unfolded.remove(entry)) unfolded.add(entry);
        double fromTop = maxScroll() - scrollTarget;
        rebuild();
        scrollTarget = Math.max(0, Math.min(maxScroll(), maxScroll() - fromTop)); // what is above stays in place
        scroll = scrollTarget;
        return true;
    }

    void select(long start, long end) {
        selectionStart = start;
        selectionEnd = end;
    }

    void extendSelection(long end) {
        if (selectionStart >= 0 && end >= 0) selectionEnd = end;
    }

    boolean hasSelection() {
        return selectionStart >= 0;
    }

    private boolean isSelected(Entry entry) {
        return selectionStart >= 0 && entry.number() >= Math.min(selectionStart, selectionEnd)
                && entry.number() <= Math.max(selectionStart, selectionEnd);
    }

    /** The selected entries as text, one per line. */
    String selectedText() {
        StringBuilder text = new StringBuilder();
        for (Row row : rows) {
            if (!row.first() || !isSelected(row.entry())) continue;
            Entry entry = row.entry();
            if (!text.isEmpty()) text.append('\n');
            text.append('[').append(TIME.format(Instant.ofEpochMilli(entry.time()))).append("] ");
            if (entry.kind() == Kind.COMMAND) text.append("> ");
            if (!entry.source().isEmpty()) text.append('[').append(entry.source()).append("] ");
            text.append(plain(entry.text()));
        }
        return text.toString();
    }

    // --- drawing ------------------------------------------------------------------------------

    /** Top of the oldest row. A log that does not fill the view starts at its top. */
    private double firstRowTop() {
        double content = rows.size() * ROW + 2 * PADDING;
        return content <= viewHeight() ? PADDING : viewHeight() - content + PADDING + scroll;
    }

    void draw(Canvas canvas, double mouseX, double mouseY) {
        update();
        animate();
        canvas.clip(left, top, right, bottom);
        canvas.push(left, top, scale);
        double start = firstRowTop();
        int pointed = rowAt(mouseX, mouseY);
        long hovered = pointed < 0 ? -1 : rows.get(pointed).entry().number();
        String shownTime = "";
        int from = Math.max(0, (int) Math.floor(-start / ROW));
        int to = Math.min(rows.size(), (int) Math.ceil((viewHeight() - start) / ROW));
        for (int i = from; i < to; i++) {
            Row row = rows.get(i);
            int y = (int) Math.round(start + i * ROW);
            drawRow(canvas, row, y, hovered, pointed == i);
            String time = TIME.format(Instant.ofEpochMilli(row.entry().time()));
            if (!row.first() || time.equals(shownTime) || y < -2) continue; // the same second as above
            canvas.plainText(font, Component.literal(time).getVisualOrderText(), PADDING + 4, y + 1, Draw.FAINT);
            shownTime = time;
        }
        canvas.pop();
        canvas.unclip();
        drawScrollbar(canvas, mouseX, mouseY);
    }

    /** The same speed at any frame rate. */
    private void animate() {
        long now = System.nanoTime();
        double seconds = Math.min(0.1, (now - lastFrame) / 1e9);
        lastFrame = now;
        scroll += (scrollTarget - scroll) * (1 - Math.exp(-seconds * 22));
        if (Math.abs(scrollTarget - scroll) < 0.5) scroll = scrollTarget;
        scroll = Math.max(0, Math.min(maxScroll(), scroll));
    }

    private void drawRow(Canvas canvas, Row row, int y, long hovered, boolean pointed) {
        Entry entry = row.entry();
        int end = width() - BAR - 2;
        int color = color(entry.kind());
        int bar = switch (entry.kind()) {
            case ERROR, FAILURE -> Draw.RED;
            case WARN -> Draw.AMBER;
            case COMMAND -> Draw.GREEN;
            default -> 0;
        };
        if (isSelected(entry)) canvas.fill(2, y, end, y + ROW, 0x503B82F6);
        else if (bar != 0) canvas.fill(2, y, end, y + ROW, Draw.fade(bar, entry.kind() == Kind.COMMAND ? 0.07 : 0.09));
        if (hovered == entry.number()) canvas.fill(2, y, end, y + ROW, 0x0CFFFFFF);
        if (bar != 0) canvas.fill(2, y, 3, y + ROW, bar);
        int x = textLeft();
        if (row.first() && entry.kind() == Kind.COMMAND) Draw.pixels(canvas, Draw.CHEVRON, x - 8, y + 3, Draw.GREEN);
        if (row.fold()) {
            canvas.plainText(font, row.text(), x, y + 1, pointed ? Draw.TEXT : Draw.BLUE);
            return;
        }
        if (!query.isEmpty()) highlight(canvas, row.plain(), x, y);
        canvas.plainText(font, row.text(), x, y + 1, color);
    }

    private void highlight(Canvas canvas, String text, int x, int y) {
        String lower = text.toLowerCase(Locale.ROOT);
        if (lower.length() != text.length()) return; // a few letters change their length
        for (int at = lower.indexOf(query); at >= 0; at = lower.indexOf(query, at + query.length())) {
            int start = x + font.width(text.substring(0, at));
            canvas.fill(start - 1, y, start + font.width(text.substring(at, at + query.length())), y + ROW, 0x70E3B341);
        }
    }

    private static int color(Kind kind) {
        return switch (kind) {
            case COMMAND -> Draw.TEXT;
            case OUTPUT -> 0xFFA5E3AE;
            case WARN -> Draw.AMBER;
            case ERROR, FAILURE -> Draw.RED;
            case NOTICE -> Draw.DIM;
            case INFO -> Draw.SOFT;
        };
    }

    private void drawScrollbar(Canvas canvas, double mouseX, double mouseY) {
        double max = maxScroll();
        if (max <= 0) return;
        double thumb = thumbHeight();
        int y = (int) Math.round(top + (bottom - top - thumb) * (1 - scroll / max));
        boolean hovered = isOverScrollbar(mouseX, mouseY);
        Draw.round(canvas, right - BAR - 2, y, right - 2, y + (int) thumb, hovered ? 0xFF6B7684 : 0xFF3A424E);
    }
}
