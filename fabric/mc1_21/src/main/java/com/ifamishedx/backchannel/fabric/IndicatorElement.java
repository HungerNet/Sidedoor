package com.ifamishedx.backchannel.fabric;

import com.ifamishedx.backchannel.client.Compat;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElement;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.gui.GuiGraphics;

/** Draws the mode indicator; this interface differs between Minecraft versions. */
final class IndicatorElement implements HudElement {

    @Override
    public void render(GuiGraphics graphics, DeltaTracker delta) {
        Compat.drawIndicator(graphics);
    }
}
