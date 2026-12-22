package com.ifamishedx.backchannel.neoforge.era;

import com.ifamishedx.backchannel.client.Backchannel;
import com.ifamishedx.backchannel.client.Compat;
import net.minecraft.resources.Identifier;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.client.event.RegisterHudLayersEvent;
import net.neoforged.neoforge.client.gui.VanillaHudLayers;

/** Registers the mode indicator; this event differs between NeoForge versions. */
final class IndicatorLayer {

    static void register(IEventBus modBus) {
        modBus.addListener(RegisterHudLayersEvent.class, event -> event.registerAbove(VanillaHudLayers.CHAT,
                Identifier.fromNamespaceAndPath(Backchannel.ID, "indicator"), Compat::drawIndicator));
    }

    private IndicatorLayer() {}
}
