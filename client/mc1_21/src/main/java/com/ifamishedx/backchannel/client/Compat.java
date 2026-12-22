package com.ifamishedx.backchannel.client;

import com.mojang.brigadier.suggestion.SuggestionProvider;
import com.mojang.brigadier.suggestion.Suggestions;
import com.mojang.brigadier.suggestion.SuggestionsBuilder;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.chat.Component;

import java.util.concurrent.CompletableFuture;
import java.util.function.Function;

/** The calls that differ between Minecraft versions: 1.21.11. */
public final class Compat {

    static void showMessage(LocalPlayer player, Component message) {
        player.displayClientMessage(message, false);
    }

    static void setScreen(Minecraft client, Screen screen) {
        client.setScreen(screen);
    }

    static <S> SuggestionProvider<S> suggestions(Function<SuggestionsBuilder, CompletableFuture<Suggestions>> source) {
        return (context, builder) -> source.apply(builder);
    }

    public static void drawIndicator(GuiGraphics graphics) {
        Indicator.draw(new Indicator.Canvas() {
            @Override
            public int height() {
                return graphics.guiHeight();
            }

            @Override
            public void fill(int left, int top, int right, int bottom, int color) {
                graphics.fill(left, top, right, bottom, color);
            }

            @Override
            public void text(Font font, Component text, int x, int y, int color) {
                graphics.drawString(font, text, x, y, color);
            }
        });
    }

    private Compat() {}
}
