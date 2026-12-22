package com.ifamishedx.sidedoor.neoforge.era;

import com.ifamishedx.sidedoor.client.Sidedoor;
import com.ifamishedx.sidedoor.client.Compat;
import net.minecraft.resources.Identifier;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.client.event.RegisterHudLayersEvent;
import net.neoforged.neoforge.client.gui.VanillaHudLayers;

/** Registers the mode indicator; this event differs between NeoForge versions. */
final class IndicatorLayer {

    static void register(IEventBus modBus) {
        modBus.addListener(RegisterHudLayersEvent.class, event -> event.registerAbove(VanillaHudLayers.CHAT,
                Identifier.fromNamespaceAndPath(Sidedoor.ID, "indicator"), Compat::drawIndicator));
    }

    private IndicatorLayer() {}
}
