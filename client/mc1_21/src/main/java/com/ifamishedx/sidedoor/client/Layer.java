package com.ifamishedx.sidedoor.client;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.narration.NarrationElementOutput;
import net.minecraft.network.chat.Component;

import java.util.function.Consumer;

/**
 * Part of a screen that the screen draws itself, below or above its other widgets. It takes no
 * input. The method to override differs between Minecraft versions. Here: 1.21.11.
 */
final class Layer extends AbstractWidget {

    private final Consumer<Canvas> painter;

    Layer(int width, int height, Consumer<Canvas> painter) {
        super(0, 0, width, height, Component.empty());
        this.painter = painter;
        this.active = false;
    }

    @Override
    protected void renderWidget(GuiGraphics graphics, int mouseX, int mouseY, float delta) {
        painter.accept(Compat.canvas(graphics));
    }

    @Override
    protected void updateWidgetNarration(NarrationElementOutput output) {}
}
