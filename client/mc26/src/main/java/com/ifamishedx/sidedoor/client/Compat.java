package com.ifamishedx.sidedoor.client;

import com.mojang.brigadier.suggestion.SuggestionProvider;
import com.mojang.brigadier.suggestion.Suggestions;
import com.mojang.brigadier.suggestion.SuggestionsBuilder;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.Gui;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;

import java.lang.reflect.Method;
import java.util.concurrent.CompletableFuture;
import java.util.function.Function;

/** The calls that differ between Minecraft versions: 26.1.2 to 26.3. */
public final class Compat {

    static void showMessage(LocalPlayer player, Component message) {
        player.sendSystemMessage(message);
    }

    /** {@code Minecraft.setScreen} until 26.1.2, {@code Gui.setScreen} from 26.2. */
    private static final Method SET_SCREEN = setScreenMethod();

    static void setScreen(Minecraft client, Screen screen) {
        try {
            SET_SCREEN.invoke(SET_SCREEN.getDeclaringClass() == Minecraft.class ? client : client.gui, screen);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("Could not open a screen", e);
        }
    }

    private static Method setScreenMethod() {
        for (Class<?> owner : new Class<?>[] {Minecraft.class, Gui.class}) {
            try {
                return owner.getMethod("setScreen", Screen.class);
            } catch (NoSuchMethodException e) {
                // the other one has it
            }
        }
        throw new IllegalStateException("No setScreen method in this Minecraft version");
    }

    static <S> SuggestionProvider<S> suggestions(Function<SuggestionsBuilder, CompletableFuture<Suggestions>> source) {
        return (context, builder) -> source.apply(builder);
    }

    public static void drawIndicator(GuiGraphicsExtractor graphics) {
        Indicator.draw(canvas(graphics));
    }

    static Canvas canvas(GuiGraphicsExtractor graphics) {
        return new Canvas() {
            @Override
            public int height() {
                return graphics.guiHeight();
            }

            @Override
            public void fill(int left, int top, int right, int bottom, int color) {
                graphics.fill(left, top, right, bottom, color);
            }

            @Override
            public void gradient(int left, int top, int right, int bottom, int topColor, int bottomColor) {
                graphics.fillGradient(left, top, right, bottom, topColor, bottomColor);
            }

            @Override
            public void text(Font font, Component text, int x, int y, int color) {
                graphics.text(font, text, x, y, color);
            }

            @Override
            public void plainText(Font font, FormattedCharSequence text, int x, int y, int color) {
                graphics.text(font, text, x, y, color, false);
            }

            @Override
            public void clip(int left, int top, int right, int bottom) {
                graphics.enableScissor(left, top, right, bottom);
            }

            @Override
            public void unclip() {
                graphics.disableScissor();
            }

            @Override
            public void push(float x, float y, float scale) {
                graphics.pose().pushMatrix().translate(x, y).scale(scale);
            }

            @Override
            public void pop() {
                graphics.pose().popMatrix();
            }

            @Override
            public void raise() {
                graphics.nextStratum();
            }
        };
    }

    private Compat() {}
}
