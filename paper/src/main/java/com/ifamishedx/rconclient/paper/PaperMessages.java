package com.ifamishedx.rconclient.paper;

import com.ifamishedx.rconclient.common.RconMessage;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.TextComponent;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;

import java.util.Locale;

/** Renders {@link RconMessage} as an Adventure component. */
final class PaperMessages {

    static Component render(RconMessage message) {
        TextComponent.Builder line = Component.text();
        for (RconMessage.Part part : message.parts()) {
            NamedTextColor color = NamedTextColor.NAMES.valueOrThrow(part.color().name().toLowerCase(Locale.ROOT));
            line.append(LegacyComponentSerializer.legacySection().deserialize(part.text()).colorIfAbsent(color));
        }
        return line.build();
    }

    private PaperMessages() {}
}
