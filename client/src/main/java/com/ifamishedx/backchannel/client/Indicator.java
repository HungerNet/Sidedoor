package com.ifamishedx.backchannel.client;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.network.chat.Component;

/**
 * Shows on the HUD that chat goes to the console: a line at the left edge, in the gap between the
 * chat messages and the chat input box, so it is in view while typing.
 */
public final class Indicator {

    private static final int TEXT_COLOR = 0xFFFFFFFF;
    private static final int BACKGROUND = 0x90000000;
    private static final int DOT_SIZE = 5;

    /** The drawing calls, whose class differs between Minecraft versions. */
    interface Canvas {
        int height();

        void fill(int left, int top, int right, int bottom, int color);

        void text(Font font, Component text, int x, int y, int color);
    }

    static void draw(Canvas canvas) {
        Backchannel mod = Backchannel.get();
        String text = mod == null ? null : mod.indicatorText();
        if (text == null) return;
        Font font = Minecraft.getInstance().font;
        int left = 2;
        int top = canvas.height() - 30;
        canvas.fill(left, top, left + DOT_SIZE + font.width(text) + 9, top + 12, BACKGROUND);
        canvas.fill(left + 3, top + 3, left + 3 + DOT_SIZE, top + 3 + DOT_SIZE, mod.indicatorColor());
        canvas.text(font, Component.literal(text), left + DOT_SIZE + 6, top + 2, TEXT_COLOR);
    }

    private Indicator() {}
}
