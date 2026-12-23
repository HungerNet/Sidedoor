package com.ifamishedx.sidedoor.client;

import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.suggestion.SuggestionProvider;
import com.mojang.brigadier.suggestion.Suggestions;
import com.mojang.brigadier.suggestion.SuggestionsBuilder;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.commands.suggestions.AskServer;
import net.minecraft.commands.suggestions.SerializableCustomSuggestion;
import net.minecraft.commands.suggestions.SuggestionContext;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;

import java.util.concurrent.CompletableFuture;
import java.util.function.Function;

/** The calls that differ between Minecraft versions: 26.4.x. */
public final class Compat {

    static void showMessage(LocalPlayer player, Component message) {
        player.sendSystemMessage(message);
    }

    static void setScreen(Minecraft client, Screen screen) {
        client.gui.setScreen(screen);
    }

    static <S> SuggestionProvider<S> suggestions(Function<SuggestionsBuilder, CompletableFuture<Suggestions>> source) {
        return new ClientSuggestion(source).toBrigadier();
    }

    /**
     * NeoForge refuses a provider that is not made from Minecraft's sealed {@code CustomSuggestion},
     * and AskServer is the one to extend. It runs providers of AskServer's own type in a way that
     * fails (26.4.1.5-beta), so this has another type. That is only a marker: client commands are
     * never sent anywhere.
     */
    private static final class ClientSuggestion extends AskServer {

        private final Function<SuggestionsBuilder, CompletableFuture<Suggestions>> source;
        private final SerializableCustomSuggestion.Type<AskServer> type = SerializableCustomSuggestion.singletonType(this);

        ClientSuggestion(Function<SuggestionsBuilder, CompletableFuture<Suggestions>> source) {
            this.source = source;
        }

        @Override
        public CompletableFuture<Suggestions> generate(CommandContext<? extends SuggestionContext> context, SuggestionsBuilder builder) {
            return source.apply(builder);
        }

        @Override
        public SerializableCustomSuggestion.Type<AskServer> type() {
            return type;
        }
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
