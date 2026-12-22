package com.ifamishedx.backchannel.fabric;

import com.ifamishedx.backchannel.client.Compat;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElement;
import net.minecraft.client.gui.GuiGraphicsExtractor;

/** Draws the mode indicator; this interface differs between Minecraft versions. */
final class IndicatorElement implements HudElement {

    @Override
    public void extractRenderState(GuiGraphicsExtractor graphics) {
        Compat.drawIndicator(graphics);
    }
}
