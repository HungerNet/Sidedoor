package com.ifamishedx.sidedoor.client;

import com.ifamishedx.sidedoor.common.ChatLine;
import com.ifamishedx.sidedoor.common.Endpoint;
import com.ifamishedx.sidedoor.common.SavedServer;
import net.minecraft.ChatFormatting;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.StringWidget;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.Style;
import net.minecraft.util.FormattedCharSequence;

import java.util.ArrayList;
import java.util.List;

/** Adds or changes one saved server. */
final class ServerEditScreen extends Screen {

    private static final int WIDTH = 240;
    private static final int ROW = 34;
    private static final int SECRET = 3;
    private static final int GAME_ADDRESS = 4;

    private final Sidedoor mod;
    private final ServerListScreen parent;
    private final boolean hungerBridge;
    /** The entry being changed, or {@code null} for a new one. */
    private final SavedServer original;
    private final String[] values;
    private String error = "";
    private StringWidget errorLine;

    ServerEditScreen(Sidedoor mod, ServerListScreen parent, boolean hungerBridge) {
        this(mod, parent, hungerBridge, null, hungerBridge
                ? new String[] {"", "", "", "", ""}
                : new String[] {"", "", String.valueOf(Endpoint.Rcon.DEFAULT_PORT), "", ""});
    }

    ServerEditScreen(Sidedoor mod, ServerListScreen parent, SavedServer server) {
        this(mod, parent, server.endpoint() instanceof Endpoint.HungerBridge, server, values(server));
    }

    private ServerEditScreen(Sidedoor mod, ServerListScreen parent, boolean hungerBridge, SavedServer original, String[] values) {
        super(Component.literal((original == null ? "Add " : "Edit ") + (hungerBridge ? "HungerBridge" : "RCON") + " server"));
        this.mod = mod;
        this.parent = parent;
        this.hungerBridge = hungerBridge;
        this.original = original;
        this.values = values;
    }

    /** Name first, then in the order of {@link #labels()}. Secrets are never filled in: left empty, they are kept. */
    private static String[] values(SavedServer server) {
        if (server.endpoint() instanceof Endpoint.Rcon rcon) {
            return new String[] {server.name(), rcon.host(), String.valueOf(rcon.port()), "", server.gameAddress()};
        }
        Endpoint.HungerBridge bridge = (Endpoint.HungerBridge) server.endpoint();
        return new String[] {server.name(), bridge.url(), bridge.tokenId(), "", server.gameAddress()};
    }

    private List<String> labels() {
        String kept = original == null ? "" : " (empty: unchanged)";
        String link = "Pick when joining this address (optional)";
        return hungerBridge
                ? List.of("Name", "Address, or pickup link from /hb token create", "Token ID (not with a pickup link)", "Token secret" + (kept.isEmpty() ? " (not with a pickup link)" : kept), link)
                : List.of("Name", "Host", "Port", "Password" + kept, link);
    }

    @Override
    protected void init() {
        int left = (width - WIDTH) / 2;
        int top = Math.max(26, (height - 5 * ROW - 50) / 2);
        addRenderableWidget(new StringWidget(left, top - 16, WIDTH, 9, title, font));
        List<String> labels = labels();
        List<EditBox> boxes = new ArrayList<>();
        for (int i = 0; i < labels.size(); i++) {
            int index = i;
            Component label = Component.literal(labels.get(i));
            addRenderableWidget(new StringWidget(left, top + i * ROW, font.width(label), 9,
                    label.copy().withStyle(ChatFormatting.GRAY), font));
            EditBox box = new EditBox(font, left, top + i * ROW + 11, WIDTH, 18, label);
            box.setMaxLength(1024);
            box.setValue(values[i]);
            box.setResponder(value -> values[index] = value);
            if (i == SECRET) {
                box.addFormatter((text, start) -> FormattedCharSequence.forward("*".repeat(text.length()), Style.EMPTY));
            }
            boxes.add(addRenderableWidget(box));
        }
        int y = top + labels.size() * ROW;
        errorLine = addRenderableWidget(new StringWidget(left, y, WIDTH, 9, Component.literal(error).withStyle(ChatFormatting.RED), font));
        addRenderableWidget(Button.builder(Component.literal("Save"), button -> save()).bounds(left, y + 14, 118, 20).build());
        addRenderableWidget(Button.builder(Component.literal("Cancel"), button -> onClose()).bounds(left + 122, y + 14, 118, 20).build());
        setInitialFocus(boxes.get(0));
    }

    private void save() {
        String name = values[0].strip();
        String address = values[1].strip();
        try {
            SavedServer same = mod.service.config().find(name);
            if (same != null && !same.equals(original)) throw new IllegalArgumentException("There already is a server called " + same.name());
            if (hungerBridge && address.contains("/pickup/")) {
                new SavedServer(name, new Endpoint.Rcon("name", 1, "check")); // before the link is used up
                if (original != null && !original.name().equalsIgnoreCase(name)) {
                    throw new IllegalArgumentException("To rename, save the new name first, then the pickup link");
                }
                mod.service.pair(name, address, values[GAME_ADDRESS], parent::showStatus);
            } else {
                Endpoint endpoint = hungerBridge
                        ? new Endpoint.HungerBridge(address, values[2].strip(), secret())
                        : new Endpoint.Rcon(address, port(values[2]), secret());
                SavedServer server = new SavedServer(name, endpoint, values[GAME_ADDRESS]);
                boolean saved = mod.service.config().put(original == null ? null : original.name(), server);
                mod.service.serversChanged();
                parent.showStatus(saved ? ChatLine.success("Saved " + name) : ChatLine.error("Could not save the change (see the log)"));
            }
            onClose();
        } catch (IllegalArgumentException e) {
            error = e.getMessage();
            errorLine.setMessage(Component.literal(error).withStyle(ChatFormatting.RED));
        }
    }

    /** What was typed, or the saved one if that was left empty. */
    private String secret() {
        if (!values[SECRET].isEmpty() || original == null) return hungerBridge ? values[SECRET].strip() : values[SECRET];
        return original.endpoint() instanceof Endpoint.Rcon rcon ? rcon.password() : ((Endpoint.HungerBridge) original.endpoint()).secret();
    }

    private static int port(String text) {
        try {
            return Integer.parseInt(text.strip());
        } catch (NumberFormatException e) {
            return -1; // refused by Endpoint.Rcon with an explanation
        }
    }

    @Override
    public void onClose() {
        Compat.setScreen(minecraft, parent);
    }
}
