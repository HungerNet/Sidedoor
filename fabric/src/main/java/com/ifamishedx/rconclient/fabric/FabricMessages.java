package com.ifamishedx.rconclient.fabric;

import com.ifamishedx.rconclient.common.RconMessage;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;

/** Renders {@link RconMessage} as a Minecraft component (the game itself resolves legacy § codes). */
final class FabricMessages {

    static Component render(RconMessage message) {
        MutableComponent line = Component.empty();
        for (RconMessage.Part part : message.parts()) {
            line.append(Component.literal(part.text()).withStyle(ChatFormatting.valueOf(part.color().name())));
        }
        return line;
    }

    private FabricMessages() {}
}
