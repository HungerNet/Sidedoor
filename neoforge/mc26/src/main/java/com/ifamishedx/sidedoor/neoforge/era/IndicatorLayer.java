package com.ifamishedx.sidedoor.neoforge.era;

import com.ifamishedx.sidedoor.client.Sidedoor;
import com.ifamishedx.sidedoor.client.Compat;
import net.minecraft.resources.Identifier;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.client.event.RegisterGuiLayersEvent;
import net.neoforged.neoforge.client.gui.VanillaGuiLayers;

/** Registers the mode indicator; this event differs between NeoForge versions. */
final class IndicatorLayer {

    static void register(IEventBus modBus) {
        modBus.addListener(RegisterGuiLayersEvent.class, event -> event.registerAbove(VanillaGuiLayers.CHAT,
                Identifier.fromNamespaceAndPath(Sidedoor.ID, "indicator"), (graphics, delta) -> Compat.drawIndicator(graphics)));
    }

    private IndicatorLayer() {}
}
