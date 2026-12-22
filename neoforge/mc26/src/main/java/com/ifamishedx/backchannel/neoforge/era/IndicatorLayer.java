package com.ifamishedx.backchannel.neoforge.era;

import com.ifamishedx.backchannel.client.Backchannel;
import com.ifamishedx.backchannel.client.Compat;
import net.minecraft.resources.Identifier;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.client.event.RegisterGuiLayersEvent;
import net.neoforged.neoforge.client.gui.VanillaGuiLayers;

/** Registers the mode indicator; this event differs between NeoForge versions. */
final class IndicatorLayer {

    static void register(IEventBus modBus) {
        modBus.addListener(RegisterGuiLayersEvent.class, event -> event.registerAbove(VanillaGuiLayers.CHAT,
                Identifier.fromNamespaceAndPath(Backchannel.ID, "indicator"), (graphics, delta) -> Compat.drawIndicator(graphics)));
    }

    private IndicatorLayer() {}
}
