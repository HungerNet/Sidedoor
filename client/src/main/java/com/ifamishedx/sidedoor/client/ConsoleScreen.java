package com.ifamishedx.sidedoor.client;

import com.ifamishedx.sidedoor.common.ChatLine;
import com.ifamishedx.sidedoor.common.Completion;
import com.ifamishedx.sidedoor.common.ConsoleService;
import com.ifamishedx.sidedoor.common.SavedServer;
import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * The console window: the log of the active server, a command line with completion, and the saved
 * servers and shortcuts to click on. Drawn from rectangles and text, below and above two text
 * fields, so it is the same in every Minecraft version.
 */
final class ConsoleScreen extends Screen {

    /** What outlives the window. */
    static final class State {
        final List<String> history = new ArrayList<>();
        LogView.Filter filter = LogView.Filter.ALL;
        String input = "";
    }

    /** Something to click on, as it was last drawn. */
    private record Area(int left, int top, int right, int bottom, String tooltip, Runnable action) {
        boolean contains(double x, double y) {
            return x >= left && x < right && y >= top && y < bottom;
        }
    }

    private static final int HEADER = 24;
    private static final int FOOTER = 24;
    private static final int SIDEBAR = 112;
    private static final int SIDE_ROW = 14;
    private static final int MAX_WIDTH = 860;
    private static final int MAX_HEIGHT = 520;
    private static final int MAX_HISTORY = 100;
    private static final int POPUP_ROWS = 8;
    private static final int POPUP_ROW = 12;
    private static final double TOAST_SECONDS = 3.5;

    // By name, when the game runs: the numbers changed in Minecraft 26.3, and constants would be compiled in.
    private static final int TAB = key("key.keyboard.tab");
    private static final int PAGE_UP = key("key.keyboard.page.up");
    private static final int PAGE_DOWN = key("key.keyboard.page.down");
    private static final int F = key("key.keyboard.f");
    private static final int LEFT_BUTTON = key("key.mouse.left");

    private final Sidedoor mod;
    private final Screen parent;
    private final ConsoleService service;
    private final State state;
    private LogView log;
    private EditBox input;
    private EditBox search;
    private String searchText = "";

    private int left;
    private int top;
    private int right;
    private int bottom;
    private int logLeft;
    private double mouseX = -1;
    private double mouseY = -1;
    private List<Area> areas = new ArrayList<>();
    private int sideScroll;
    private int sideHeight;

    private boolean draggingScrollbar;
    private boolean selecting;
    /** Position in the history while stepping through it, else its size. */
    private int historyIndex;
    private String draft = "";
    private boolean settingInput;
    private Completion completion = Completion.NONE;
    private int selected;
    private int popupScroll;
    private String toast = "";
    private int toastColor;
    private long toastSince;

    ConsoleScreen(Sidedoor mod, Screen parent) {
        super(Component.literal("Sidedoor console"));
        this.mod = mod;
        this.parent = parent;
        this.service = mod.service;
        this.state = mod.consoleState;
        this.historyIndex = state.history.size();
    }

    private static int key(String name) {
        return InputConstants.getKey(name).getValue();
    }

    @Override
    protected void init() {
        int panelWidth = Math.min(MAX_WIDTH, width - (width >= 440 ? 28 : 8));
        int panelHeight = Math.min(MAX_HEIGHT, height - (height >= 260 ? 24 : 8));
        left = (width - panelWidth) / 2;
        top = (height - panelHeight) / 2;
        right = left + panelWidth;
        bottom = top + panelHeight;
        logLeft = left + (panelWidth >= 420 ? SIDEBAR : 0);

        if (log == null) log = new LogView(font);
        if (input != null) state.input = input.getValue(); // the window was resized
        log.place(logLeft + 1, top + HEADER + 1, right - 1, bottom - FOOTER - 1, textScale());
        log.filter(state.filter, searchText);

        addRenderableWidget(new Layer(width, height, this::drawWindow));
        search = field(right - 142, top + 8, 72, "Search", searchText, 64);
        search.setResponder(value -> {
            searchText = value;
            log.filter(state.filter, value);
        });
        input = field(left + 20, bottom - 16, right - left - 60, "Command", state.input, 1024);
        input.setResponder(this::typed);
        addRenderableWidget(new Layer(width, height, this::drawOverlay));
        setInitialFocus(input);
        service.watch(true);
    }

    /** What the hint says is drawn by the window: Minecraft hides it while the field has the focus. */
    private EditBox field(int x, int y, int width, String hint, String value, int maxLength) {
        EditBox field = new EditBox(font, x, y, width, 10, Component.literal(hint));
        field.setBordered(false);
        field.setTextShadow(false);
        field.setMaxLength(maxLength);
        field.setTextColor(Draw.TEXT);
        field.setValue(value);
        return addRenderableWidget(field);
    }

    /** Smaller text at large GUI scales, but always on whole pixels so that it stays sharp. */
    private float textScale() {
        int guiScale = Math.max(1, Math.round((float) minecraft.getWindow().getWidth() / width));
        return guiScale < 3 ? 1 : (float) Math.ceil(guiScale * 2 / 3.0) / guiScale;
    }

    @Override
    public void removed() {
        state.input = input == null ? "" : input.getValue();
        service.watch(false);
    }

    @Override
    public void onClose() {
        Compat.setScreen(minecraft, parent);
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    // --- commands -----------------------------------------------------------------------------

    private void send() {
        String command = input.getValue().strip();
        if (command.isEmpty()) return;
        if (ConsoleService.containsSecret("/" + command.replaceFirst("^/", ""))) { // a server would log it
            toast("Add servers in the settings or in chat", Draw.RED);
            return;
        }
        if (state.history.isEmpty() || !state.history.get(state.history.size() - 1).equals(command)) state.history.add(command);
        if (state.history.size() > MAX_HISTORY) state.history.remove(0);
        historyIndex = state.history.size();
        setInput("");
        log.scrollToEnd();
        // What it says about a server is in the log already.
        service.run(command, line -> {
            if (isFromMod(line)) toast(line);
        });
    }

    private static boolean isFromMod(ChatLine line) {
        return line.parts().get(0).text().startsWith("[Sidedoor] ");
    }

    /** Replaces the command without proposing anything for it. */
    private void setInput(String command) {
        settingInput = true;
        input.setValue(command);
        input.moveCursorToEnd(false);
        settingInput = false;
        closePopup();
    }

    private void stepThroughHistory(int step) {
        int index = historyIndex + step;
        if (index < 0 || index > state.history.size()) return;
        if (historyIndex == state.history.size()) draft = input.getValue();
        historyIndex = index;
        setInput(index == state.history.size() ? draft : state.history.get(index));
    }

    // --- completion ---------------------------------------------------------------------------

    private void typed(String value) {
        if (settingInput) return;
        historyIndex = state.history.size();
        propose();
    }

    private void propose() {
        String text = input.getValue().substring(0, input.getCursorPosition());
        if (text.isBlank()) {
            closePopup();
            return;
        }
        String asked = input.getValue();
        service.complete(text).thenAcceptAsync(result -> {
            if (!input.getValue().equals(asked) || input.getCursorPosition() != text.length()) return;
            String word = text.substring(Math.min(result.start(), text.length()));
            // Nothing to propose if the word is complete.
            completion = result.values().size() == 1 && result.values().get(0).equals(word) ? Completion.NONE : result;
            selected = 0;
            popupScroll = 0;
            showRest();
        }, minecraft);
    }

    /** Shows in gray behind the cursor what Tab would add. */
    private void showRest() {
        String rest = null;
        if (isPopupOpen() && input.getCursorPosition() == input.getValue().length()) {
            String word = input.getValue().substring(Math.min(completion.start(), input.getValue().length()));
            String value = completion.values().get(selected);
            if (value.startsWith(word)) rest = value.substring(word.length());
        }
        input.setSuggestion(rest);
    }

    private boolean isPopupOpen() {
        return !completion.values().isEmpty();
    }

    private void closePopup() {
        completion = Completion.NONE;
        input.setSuggestion(null);
    }

    private void moveInPopup(int step) {
        int size = completion.values().size();
        selected = Math.floorMod(selected + step, size);
        popupScroll = Math.max(selected - POPUP_ROWS + 1, Math.min(popupScroll, selected));
        showRest();
    }

    private void accept(int index) {
        String value = input.getValue();
        int cursor = input.getCursorPosition();
        String start = value.substring(0, Math.min(completion.start(), cursor)) + completion.values().get(index);
        settingInput = true;
        input.setValue(start + value.substring(cursor));
        input.moveCursorTo(start.length(), false);
        settingInput = false;
        closePopup();
    }

    // --- input --------------------------------------------------------------------------------

    @Override
    public boolean keyPressed(KeyEvent event) {
        boolean searching = search.isFocused();
        if (event.isEscape()) {
            if (isPopupOpen()) {
                closePopup();
            } else if (log.hasSelection()) {
                log.select(-1, -1);
            } else if (searching || !searchText.isEmpty()) {
                search.setValue("");
                setFocused(input);
            } else {
                onClose();
            }
            return true;
        }
        if (mod.consoleKey.matches(event)) {
            onClose();
            return true;
        }
        if (event.isCopy() && log.hasSelection()) {
            minecraft.keyboardHandler.setClipboard(log.selectedText());
            log.select(-1, -1);
            toast("Copied", Draw.GREEN);
            return true;
        }
        if (event.key() == F && event.hasControlDownWithQuirk()) {
            setFocused(search);
            return true;
        }
        if (event.key() == PAGE_UP || event.key() == PAGE_DOWN) {
            log.scrollPages(event.key() == PAGE_UP ? 1 : -1);
            return true;
        }
        if (event.key() == TAB) {
            if (searching) setFocused(input);
            else if (isPopupOpen()) accept(selected);
            else propose();
            return true;
        }
        if (event.isConfirmation()) {
            if (searching) setFocused(input);
            else send();
            return true;
        }
        if (!searching && (event.isUp() || event.isDown())) {
            int step = event.isUp() ? -1 : 1;
            if (isPopupOpen()) moveInPopup(step);
            else stepThroughHistory(step);
            return true;
        }
        return super.keyPressed(event);
    }

    @Override
    public void mouseMoved(double x, double y) {
        mouseX = x;
        mouseY = y;
    }

    @Override
    public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        mouseMoved(event.x(), event.y());
        if (event.button() != LEFT_BUTTON) return super.mouseClicked(event, doubleClick);
        // The last one drawn is on top.
        for (int i = areas.size() - 1; i >= 0; i--) {
            Area area = areas.get(i);
            if (!area.contains(mouseX, mouseY) || area.action() == null) continue;
            area.action().run();
            return true;
        }
        closePopup();
        if (log.isOverScrollbar(mouseX, mouseY)) {
            draggingScrollbar = true;
            log.dragScrollbar(mouseY);
            return true;
        }
        if (log.contains(mouseX, mouseY)) {
            setFocused(input);
            if (log.clickFold(mouseX, mouseY)) return true;
            long entry = log.entryAt(mouseX, mouseY);
            log.select(entry, entry);
            selecting = entry >= 0;
            return true;
        }
        if (mouseX < left || mouseX >= right || mouseY < top || mouseY >= bottom) return true; // not closed by accident
        if (super.mouseClicked(event, doubleClick)) return true;
        setFocused(input);
        return true;
    }

    @Override
    public boolean mouseDragged(MouseButtonEvent event, double deltaX, double deltaY) {
        mouseMoved(event.x(), event.y());
        if (draggingScrollbar) {
            log.dragScrollbar(mouseY);
            return true;
        }
        if (selecting) {
            log.extendSelection(log.entryAt(mouseX, mouseY));
            return true;
        }
        return super.mouseDragged(event, deltaX, deltaY);
    }

    @Override
    public boolean mouseReleased(MouseButtonEvent event) {
        if (selecting && log.hasSelection()) toast("Ctrl+C copies the selection", Draw.SOFT);
        draggingScrollbar = false;
        selecting = false;
        return super.mouseReleased(event);
    }

    @Override
    public boolean mouseScrolled(double x, double y, double horizontal, double vertical) {
        if (isPopupOpen() && y > bottom - FOOTER - POPUP_ROWS * POPUP_ROW - 4 && completion.values().size() > POPUP_ROWS && isOverPopup(x, y)) {
            popupScroll = (int) Math.max(0, Math.min(completion.values().size() - POPUP_ROWS, popupScroll - Math.signum(vertical)));
        } else if (x < logLeft && x >= left) {
            int visible = bottom - FOOTER - top - HEADER;
            sideScroll = (int) Math.max(0, Math.min(Math.max(0, sideHeight - visible), sideScroll - vertical * SIDE_ROW));
        } else {
            log.scrollLines(vertical * 3);
        }
        return true;
    }

    // --- drawing ------------------------------------------------------------------------------

    private void drawWindow(Canvas canvas) {
        areas = new ArrayList<>();
        SavedServer server = service.config().active();
        for (int i = 1; i <= 4; i++) {
            Draw.round(canvas, left - i, top - i + 1, right + i, bottom + i + 1, 0x1C000000); // shadow
        }
        Draw.box(canvas, left, top, right, bottom, Draw.PANEL, Draw.LINE);
        canvas.gradient(left + 1, top + 1, right - 1, top + HEADER, 0xFF1D222B, Draw.BAR);
        canvas.fill(left + 1, top + HEADER, right - 1, top + HEADER + 1, Draw.LINE);
        canvas.fill(left + 1, bottom - FOOTER, right - 1, bottom - 1, Draw.BAR);
        canvas.fill(left + 1, bottom - FOOTER - 1, right - 1, bottom - FOOTER, Draw.LINE);
        if (server != null) log.show(service.log(server));
        drawHeader(canvas, server);
        if (logLeft > left) drawSidebar(canvas, server);
        if (server == null) {
            drawMessage(canvas, "No server yet", "Add one to use its console here.");
            int x = (logLeft + right) / 2;
            int y = (top + bottom) / 2 + 14;
            button(canvas, "Add a server", x - 40, y, x + 40, this::openSettings);
        } else {
            log.draw(canvas, hovers(logLeft, top + HEADER, right, bottom - FOOTER) ? mouseX : -1, mouseY);
            if (log.isEmpty()) drawEmpty(canvas);
            else if (!log.isAtEnd()) drawJump(canvas);
        }
        drawFooter(canvas, server);
    }

    private void drawHeader(Canvas canvas, SavedServer server) {
        int y = top + 8;
        Draw.door(canvas, left + 8, top + 7);
        int x = left + 23;
        int limit = right - 156 - 6;
        if (right - left >= 520) {
            text(canvas, "Sidedoor", x, y, Draw.TEXT);
            x += font.width("Sidedoor") + 8;
            canvas.fill(x, top + 7, x + 1, top + HEADER - 6, Draw.LINE);
            x += 8;
        }
        if (right - left >= 400) limit -= drawFilters(canvas, limit);
        if (server != null) {
            boolean connected = service.isConnected();
            dot(canvas, x, y + 2, connected ? Draw.GREEN : Draw.RED);
            int pill = service.live() == ConsoleService.Live.UNSUPPORTED ? 0 : 40;
            String name = shorten(server.name(), Math.max(20, limit - x - 12 - pill));
            text(canvas, name, x + 9, y, Draw.TEXT);
            area(x - 2, top + 4, x + 11 + font.width(name), top + HEADER - 3,
                    (connected ? "Connected: " : "Not connected: ") + server.endpoint().type() + ", " + server.endpoint().address(), null);
            x += 9 + font.width(name) + 7;
            if (pill > 0 && x + pill <= limit) drawLive(canvas, x);
        }

        Draw.box(canvas, right - 156, top + 4, right - 66, top + HEADER - 4, Draw.FIELD, search.isFocused() ? 0xFF3F7F4C : Draw.LINE);
        Draw.pixels(canvas, Draw.SEARCH, right - 152, top + 9, Draw.DIM);
        if (searchText.isEmpty()) text(canvas, "Search", right - 142, top + 8, Draw.FAINT);
        icon(canvas, Draw.TRASH, right - 58, "Clear this window", () -> {
            if (server != null) service.log(server).clear();
            log.select(-1, -1);
        });
        icon(canvas, Draw.GEAR, right - 40, "Settings", this::openSettings);
        icon(canvas, Draw.CLOSE, right - 22, "Close (Esc)", this::onClose);
    }

    /** All, warnings, errors. Returns the width it takes. */
    private int drawFilters(Canvas canvas, int end) {
        int width = 0;
        for (LogView.Filter filter : LogView.Filter.values()) width += font.width(filter.label) + 10;
        int x = end - width;
        Draw.box(canvas, x - 1, top + 4, end + 1, top + HEADER - 4, Draw.FIELD, Draw.LINE);
        for (LogView.Filter filter : LogView.Filter.values()) {
            int next = x + font.width(filter.label) + 10;
            boolean on = state.filter == filter;
            int color = filter == LogView.Filter.ERRORS ? Draw.RED : filter == LogView.Filter.WARNINGS ? Draw.AMBER : Draw.TEXT;
            if (on) Draw.round(canvas, x + 1, top + 6, next - 1, top + HEADER - 6, Draw.fade(color, 0.18));
            else if (hovers(x, top + 5, next, top + HEADER - 5)) Draw.round(canvas, x + 1, top + 6, next - 1, top + HEADER - 6, Draw.HOVER);
            text(canvas, filter.label, x + 5, top + 8, on ? color : Draw.DIM);
            area(x, top + 5, next, top + HEADER - 5, filter == LogView.Filter.WARNINGS ? "Warnings and errors" : null, () -> {
                state.filter = filter;
                log.filter(filter, searchText);
            });
            x = next;
        }
        return width + 8;
    }

    private void drawLive(Canvas canvas, int x) {
        ConsoleService.Live live = service.live();
        boolean on = live == ConsoleService.Live.ON;
        int color = on ? Draw.GREEN : live == ConsoleService.Live.OFF ? Draw.DIM : Draw.AMBER;
        int end = x + 34;
        Draw.round(canvas, x, top + 6, end, top + HEADER - 6, Draw.fade(color, hovers(x, top + 5, end, top + HEADER - 5) ? 0.28 : 0.16));
        dot(canvas, x + 4, top + 10, live == ConsoleService.Live.OFF ? color : Draw.fade(color, Draw.pulse(0.35, on ? 2 : 0.8, 0)));
        text(canvas, "Live", x + 12, top + 8, color);
        area(x, top + 5, end, top + HEADER - 5, switch (live) {
            case ON -> "The server's console as it happens. Click to pause.";
            case CONNECTING -> "Connecting to the live console...";
            default -> "The live console is off. Click to turn it on.";
        }, () -> service.watch(live == ConsoleService.Live.OFF));
    }

    private void drawSidebar(Canvas canvas, SavedServer active) {
        int from = top + HEADER + 1;
        int to = bottom - FOOTER - 1;
        canvas.fill(left + 1, from, logLeft, to, Draw.SIDE);
        canvas.fill(logLeft, from, logLeft + 1, to, Draw.LINE);
        canvas.clip(left + 1, from, logLeft, to);
        int y = from + 7 - sideScroll;
        text(canvas, "SERVERS", left + 9, y, Draw.FAINT);
        y += 12;
        for (SavedServer server : service.config().servers()) {
            boolean current = server.equals(active);
            int color = !current ? Draw.FAINT : service.isConnected() ? Draw.GREEN : Draw.RED;
            sideRow(y, current, canvas, server.endpoint().type() + ", " + server.endpoint().address(), from, to, () -> {
                if (!server.equals(service.config().active())) closePopup();
                service.use(server.name(), line -> {}); // the dot and the log show how it goes
            });
            dot(canvas, left + 10, y + 5, color);
            text(canvas, shorten(server.name(), SIDEBAR - 28), left + 20, y + 3, current ? Draw.TEXT : Draw.SOFT);
            y += SIDE_ROW;
        }
        y += 9;
        text(canvas, "SHORTCUTS", left + 9, y, Draw.FAINT);
        y += 12;
        Map<String, String> shortcuts = service.config().shortcuts();
        for (Map.Entry<String, String> shortcut : shortcuts.entrySet()) {
            sideRow(y, false, canvas, "Runs: " + shortcut.getValue(), from, to, () -> {
                log.scrollToEnd();
                service.run(shortcut.getValue(), line -> {
                    if (isFromMod(line)) toast(line);
                });
            });
            Draw.pixels(canvas, Draw.PLAY, left + 11, y + 5, Draw.GREEN);
            text(canvas, shorten(shortcut.getKey(), SIDEBAR - 28), left + 20, y + 3, Draw.SOFT);
            y += SIDE_ROW;
        }
        if (shortcuts.isEmpty()) {
            text(canvas, "/sd shortcut add", left + 9, y + 1, Draw.FAINT);
            y += SIDE_ROW;
        }
        sideHeight = y + sideScroll - from + 4;
        canvas.unclip();
    }

    private void sideRow(int y, boolean current, Canvas canvas, String tooltip, int from, int to, Runnable action) {
        boolean hovered = mouseY >= from && mouseY < to && hovers(left + 4, y, logLeft - 4, y + SIDE_ROW);
        if (current) {
            Draw.round(canvas, left + 4, y, logLeft - 4, y + SIDE_ROW, 0x2656D364);
            canvas.fill(left + 4, y + 3, left + 5, y + SIDE_ROW - 3, Draw.GREEN);
        } else if (hovered) {
            Draw.round(canvas, left + 4, y, logLeft - 4, y + SIDE_ROW, Draw.HOVER);
        }
        if (y >= from - SIDE_ROW && y < to) area(left + 4, Math.max(from, y), logLeft - 4, Math.min(to, y + SIDE_ROW), tooltip, action);
    }

    private void drawFooter(Canvas canvas, SavedServer server) {
        Draw.box(canvas, left + 5, bottom - FOOTER + 3, right - 5, bottom - 4, Draw.FIELD, input.isFocused() ? 0xFF3F7F4C : Draw.LINE);
        Draw.pixels(canvas, Draw.CHEVRON, left + 11, bottom - 15, server == null ? Draw.FAINT : Draw.GREEN);
        if (input.getValue().isEmpty()) {
            text(canvas, server == null ? "Add a server first" : "Type a command for " + server.name(), left + 20, bottom - 16, Draw.FAINT);
        }
        int x = right - 26;
        if (service.isRunning()) {
            for (int i = 0; i < 3; i++) dot(canvas, x + 1 + i * 5, bottom - 14, 3, Draw.fade(Draw.GREEN, Draw.pulse(0.2, 0.9, -i * 0.2)));
        } else {
            boolean ready = !input.getValue().isBlank();
            boolean hovered = hovers(x - 3, bottom - FOOTER + 5, right - 7, bottom - 6);
            if (ready && hovered) Draw.round(canvas, x - 3, bottom - FOOTER + 5, right - 7, bottom - 6, Draw.HOVER);
            Draw.pixels(canvas, Draw.ENTER, x + 3, bottom - 15, ready ? Draw.GREEN : Draw.FAINT);
            if (ready) area(x - 3, bottom - FOOTER + 5, right - 7, bottom - 6, "Run (Enter)", this::send);
        }
    }

    private void drawEmpty(Canvas canvas) {
        if (log.isFiltered()) {
            drawMessage(canvas, "Nothing found", "No line fits the search and filter.");
        } else if (service.live() == ConsoleService.Live.UNSUPPORTED) {
            drawMessage(canvas, "Ready", "RCON shows what you run here, not the live console.");
        } else {
            drawMessage(canvas, "Ready", "The server's console appears here.");
        }
    }

    private void drawMessage(Canvas canvas, String title, String detail) {
        int middle = (logLeft + right) / 2;
        int y = (top + bottom) / 2 - 14;
        text(canvas, title, middle - font.width(title) / 2, y, Draw.SOFT);
        String line = shorten(detail, right - logLeft - 16);
        text(canvas, line, middle - font.width(line) / 2, y + 13, Draw.FAINT);
    }

    /** Back to the newest line. */
    private void drawJump(Canvas canvas) {
        String label = log.unread() == 0 ? "Latest" : log.unread() + " new";
        int end = right - 12;
        int start = end - font.width(label) - 20;
        int y = bottom - FOOTER - 20;
        boolean hovered = hovers(start, y, end, y + 14);
        Draw.box(canvas, start, y, end, y + 14, hovered ? 0xFF25402B : 0xFF1B2E20, 0xFF3F7F4C);
        Draw.pixels(canvas, Draw.DOWN, start + 6, y + 5, Draw.GREEN);
        text(canvas, label, start + 15, y + 3, Draw.TEXT);
        area(start, y, end, y + 14, null, log::scrollToEnd);
    }

    /** Above the text fields: proposals, messages and tooltips. */
    private void drawOverlay(Canvas canvas) {
        canvas.raise();
        double age = (System.nanoTime() - toastSince) / 1e9;
        if (!toast.isEmpty() && age < TOAST_SECONDS) {
            double shown = Math.min(1, Math.min(age * 6, (TOAST_SECONDS - age) * 3));
            String text = shorten(toast, right - logLeft - 40);
            int middle = (logLeft + right) / 2;
            int half = font.width(text) / 2 + 8;
            int y = top + HEADER + 6;
            Draw.box(canvas, middle - half, y, middle + half, y + 16, Draw.fade(0xFF1D222B, shown), Draw.fade(Draw.LINE, shown));
            if (shown > 0.1) text(canvas, text, middle - half + 8, y + 4, Draw.fade(toastColor, shown));
        }
        if (isPopupOpen()) {
            drawPopup(canvas);
            return;
        }
        for (int i = areas.size() - 1; i >= 0; i--) {
            Area area = areas.get(i);
            if (!area.contains(mouseX, mouseY)) continue;
            if (area.tooltip() != null) drawTooltip(canvas, area.tooltip());
            return;
        }
    }

    private int popupWidth() {
        int widest = 40;
        int rows = Math.min(200, completion.values().size());
        for (int i = 0; i < rows; i++) widest = Math.max(widest, font.width(completion.values().get(i)));
        return Math.min(right - left - 24, widest + 14);
    }

    private int popupLeft() {
        int word = font.width(input.getValue().substring(0, Math.min(completion.start(), input.getValue().length())));
        return Math.max(left + 6, Math.min(input.getX() + word - 6, right - 8 - popupWidth()));
    }

    private int popupTop() {
        return bottom - FOOTER - 3 - Math.min(POPUP_ROWS, completion.values().size()) * POPUP_ROW - 2;
    }

    private boolean isOverPopup(double x, double y) {
        return x >= popupLeft() && x < popupLeft() + popupWidth() && y >= popupTop() && y < bottom - FOOTER;
    }

    private void drawPopup(Canvas canvas) {
        List<String> values = completion.values();
        int rows = Math.min(POPUP_ROWS, values.size());
        int x = popupLeft();
        int y = popupTop();
        int end = x + popupWidth();
        Draw.box(canvas, x, y, end, y + rows * POPUP_ROW + 2, 0xFF1A1F27, 0xFF39414D);
        for (int i = popupScroll; i < Math.min(values.size(), popupScroll + rows); i++) {
            int index = i;
            int rowTop = y + 1 + (i - popupScroll) * POPUP_ROW;
            if (i == selected) canvas.fill(x + 1, rowTop, end - 1, rowTop + POPUP_ROW, 0x4056D364);
            else if (hovers(x, rowTop, end, rowTop + POPUP_ROW)) canvas.fill(x + 1, rowTop, end - 1, rowTop + POPUP_ROW, Draw.HOVER);
            text(canvas, shorten(values.get(i), end - x - 12), x + 6, rowTop + 2, i == selected ? Draw.TEXT : Draw.SOFT);
            area(x, rowTop, end, rowTop + POPUP_ROW, null, () -> {
                accept(index);
                setFocused(input);
            });
        }
        if (values.size() > rows) {
            int track = rows * POPUP_ROW;
            int thumb = Math.max(6, track * rows / values.size());
            int thumbTop = y + 1 + (track - thumb) * popupScroll / (values.size() - rows);
            canvas.fill(end - 3, thumbTop, end - 1, thumbTop + thumb, 0xFF6B7684);
        }
    }

    private void drawTooltip(Canvas canvas, String tooltip) {
        String text = shorten(tooltip, width - 20);
        int x = (int) Math.max(4, Math.min(mouseX + 8, width - font.width(text) - 14));
        int y = (int) mouseY + 12;
        if (y + 16 > height) y = (int) mouseY - 18;
        Draw.box(canvas, x, y, x + font.width(text) + 10, y + 15, 0xFF1D222B, 0xFF39414D);
        text(canvas, text, x + 5, y + 4, Draw.SOFT);
    }

    // --- pieces -------------------------------------------------------------------------------

    private void icon(Canvas canvas, String[] pixels, int x, String tooltip, Runnable action) {
        boolean hovered = hovers(x, top + 4, x + 16, top + HEADER - 4);
        if (hovered) Draw.round(canvas, x, top + 4, x + 16, top + HEADER - 4, Draw.HOVER);
        Draw.pixels(canvas, pixels, x + (16 - pixels[0].length()) / 2, top + 12 - pixels.length / 2, hovered ? Draw.TEXT : Draw.DIM);
        area(x, top + 4, x + 16, top + HEADER - 4, tooltip, action);
    }

    private void button(Canvas canvas, String label, int x, int y, int end, Runnable action) {
        boolean hovered = hovers(x, y, end, y + 18);
        Draw.box(canvas, x, y, end, y + 18, hovered ? 0xFF2B5535 : 0xFF1F3F27, 0xFF3F7F4C);
        text(canvas, label, (x + end - font.width(label)) / 2, y + 5, Draw.TEXT);
        area(x, y, end, y + 18, null, action);
    }

    private static void dot(Canvas canvas, int x, int y, int color) {
        dot(canvas, x, y, 5, color);
    }

    private static void dot(Canvas canvas, int x, int y, int size, int color) {
        Draw.round(canvas, x, y, x + size, y + size, color);
    }

    private void text(Canvas canvas, String text, int x, int y, int color) {
        canvas.plainText(font, Component.literal(text).getVisualOrderText(), x, y, color);
    }

    private String shorten(String text, int maxWidth) {
        return font.width(text) <= maxWidth ? text : font.plainSubstrByWidth(text, maxWidth - font.width("...")) + "...";
    }

    private void area(int left, int top, int right, int bottom, String tooltip, Runnable action) {
        areas.add(new Area(left, top, right, bottom, tooltip, action));
    }

    private boolean hovers(int left, int top, int right, int bottom) {
        return mouseX >= left && mouseX < right && mouseY >= top && mouseY < bottom && !(isPopupOpen() && isOverPopup(mouseX, mouseY) && top < popupTop());
    }

    private void openSettings() {
        Compat.setScreen(minecraft, mod.settingsScreen(this));
    }

    /** Callable from any thread. */
    private void toast(ChatLine line) {
        String text = line.parts().get(0).text();
        minecraft.execute(() -> toast(isFromMod(line) ? text.substring("[Sidedoor] ".length()) : text, switch (line.parts().get(0).color()) {
            case RED -> Draw.RED;
            case GREEN -> Draw.GREEN;
            default -> Draw.SOFT;
        }));
    }

    private void toast(String text, int color) {
        toast = text;
        toastColor = color;
        toastSince = System.nanoTime();
    }
}
