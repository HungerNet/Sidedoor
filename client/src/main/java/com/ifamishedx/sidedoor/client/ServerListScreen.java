package com.ifamishedx.sidedoor.client;

import com.ifamishedx.sidedoor.common.ChatLine;
import com.ifamishedx.sidedoor.common.Config;
import com.ifamishedx.sidedoor.common.SavedServer;
import net.minecraft.ChatFormatting;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.StringWidget;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import java.util.List;

/**
 * The settings: saved servers and the indicator. Made of plain widgets only, because what a
 * screen can override to draw something itself changed in almost every Minecraft version.
 */
final class ServerListScreen extends Screen {

    private static final int WIDTH = 310;
    private static final int ROW = 24;

    private final Sidedoor mod;
    private final Screen parent;
    private int page;
    private Component status = Component.empty();
    private boolean shown;

    ServerListScreen(Sidedoor mod, Screen parent) {
        super(Component.literal("Sidedoor"));
        this.mod = mod;
        this.parent = parent;
    }

    @Override
    protected void init() {
        Config config = mod.service.config();
        List<SavedServer> servers = config.servers();
        SavedServer active = config.active();
        int left = (width - WIDTH) / 2;

        addRenderableWidget(centered(title, 10));
        shown = true;
        addRenderableWidget(centered(status, 24));

        int top = 40;
        int bottom = height - 56;
        int perPage = Math.max(1, (bottom - top) / ROW);
        int pages = Math.max(1, (servers.size() + perPage - 1) / perPage);
        page = Math.min(page, pages - 1);
        for (int i = page * perPage; i < Math.min(servers.size(), (page + 1) * perPage); i++) {
            SavedServer server = servers.get(i);
            int y = top + (i - page * perPage) * ROW;
            boolean current = server.equals(active);
            addRenderableWidget(Button.builder(Component.literal((current ? "> " : "") + server.name())
                                    .withStyle(current ? ChatFormatting.GREEN : ChatFormatting.WHITE)
                                    .append(Component.literal("  " + server.endpoint().type()).withStyle(ChatFormatting.GRAY)),
                            button -> mod.service.use(server.name(), this::showStatus))
                    .bounds(left, y, WIDTH - 108, 20)
                    .tooltip(Tooltip.create(Component.literal(server.endpoint().address()
                            + (server.gameAddress().isEmpty() ? "" : "\nPicked when you join " + server.gameAddress()) + (current ? "\nIn use. Click to reconnect." : "\nClick to use"))))
                    .build());
            addRenderableWidget(Button.builder(Component.literal("Edit"), button -> open(new ServerEditScreen(mod, this, server)))
                    .bounds(left + WIDTH - 104, y, 50, 20).build());
            addRenderableWidget(Button.builder(Component.literal("Remove"), button -> mod.service.remove(server.name(), this::showStatus))
                    .bounds(left + WIDTH - 50, y, 50, 20).build());
        }
        if (servers.isEmpty()) {
            addRenderableWidget(centered(Component.literal("No saved servers yet").withStyle(ChatFormatting.GRAY), top + 16));
        }

        int y = height - 52;
        addRenderableWidget(Button.builder(Component.literal("Add RCON"), button -> open(new ServerEditScreen(mod, this, false)))
                .bounds(left, y, 100, 20).build());
        addRenderableWidget(Button.builder(Component.literal("Add HungerBridge"), button -> open(new ServerEditScreen(mod, this, true)))
                .bounds(left + 105, y, 100, 20).build());
        Button previous = addRenderableWidget(Button.builder(Component.literal("<"), button -> turnTo(page - 1))
                .bounds(left + 210, y, 48, 20).build());
        previous.active = page > 0;
        Button next = addRenderableWidget(Button.builder(Component.literal(">"), button -> turnTo(page + 1))
                .bounds(left + 262, y, 48, 20).build());
        next.active = page < pages - 1;

        addRenderableWidget(Button.builder(Component.literal("Mode indicator: " + (config.indicator() ? "ON" : "OFF")), button -> {
            if (!config.setIndicator(!config.indicator())) showStatus(ChatLine.error("Could not save the change (see the log)"));
            rebuildWidgets();
        }).bounds(left, y + 24, 116, 20).build());
        addRenderableWidget(Button.builder(Component.literal("Console"), button -> {
            if (parent instanceof ConsoleScreen) onClose();
            else mod.openConsole(this);
        }).bounds(left + 120, y + 24, 93, 20).build());
        addRenderableWidget(Button.builder(Component.literal("Done"), button -> onClose())
                .bounds(left + 217, y + 24, 93, 20).build());
    }

    /** Placed by hand: whether the widget itself centers its text depends on the Minecraft version. */
    private StringWidget centered(Component text, int y) {
        int textWidth = font.width(text);
        return new StringWidget((width - textWidth) / 2, y, textWidth, 9, text, font);
    }

    private void turnTo(int page) {
        this.page = page;
        rebuildWidgets();
    }

    private void open(Screen screen) {
        Compat.setScreen(minecraft, screen);
    }

    /** Callable from any thread. */
    void showStatus(ChatLine line) {
        minecraft.execute(() -> {
            status = ChatText.render(line);
            if (shown) rebuildWidgets(); // the servers may have changed too
        });
    }

    @Override
    public void onClose() {
        Compat.setScreen(minecraft, parent);
    }
}
