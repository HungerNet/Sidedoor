package com.ifamishedx.sidedoor.client;

import net.minecraft.client.gui.Font;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;

/** The drawing calls, whose class differs between Minecraft versions. Colors are ARGB. */
interface Canvas {

    int height();

    void fill(int left, int top, int right, int bottom, int color);

    void gradient(int left, int top, int right, int bottom, int topColor, int bottomColor);

    void text(Font font, Component text, int x, int y, int color);

    /** Without a shadow. */
    void plainText(Font font, FormattedCharSequence text, int x, int y, int color);

    /** Until {@link #unclip}, only what is inside is drawn. */
    void clip(int left, int top, int right, int bottom);

    void unclip();

    /** Until {@link #pop}, coordinates start at {@code x}, {@code y} and are {@code scale} times as large. */
    void push(float x, float y, float scale);

    void pop();

    /** What follows covers everything drawn so far, also text. */
    void raise();
}
