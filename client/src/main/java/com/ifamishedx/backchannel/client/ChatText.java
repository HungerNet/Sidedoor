package com.ifamishedx.backchannel.client;

import com.ifamishedx.backchannel.common.ChatLine;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;

/** Renders {@link ChatLine} as a Minecraft component (the game itself resolves legacy § codes). */
final class ChatText {

    static Component render(ChatLine line) {
        MutableComponent text = Component.empty();
        for (ChatLine.Part part : line.parts()) {
            text.append(Component.literal(part.text()).withStyle(ChatFormatting.valueOf(part.color().name())));
        }
        return text;
    }

    private ChatText() {}
}
